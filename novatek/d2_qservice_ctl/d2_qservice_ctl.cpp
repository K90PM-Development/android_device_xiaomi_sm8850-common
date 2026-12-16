/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "d2_qservice_ctl"

#include <android-base/properties.h>
#include <binder/IServiceManager.h>
#include <binder/Parcel.h>
#include <binder/ProcessState.h>
#include <log/log.h>
#include <sys/system_properties.h>
#include <utils/String16.h>

#include <chrono>
#include <cstdint>
#include <string>
#include <thread>

namespace {

constexpr const char* kReqProp = "system_ext.novatek.dualdpu.state";
constexpr const char* kAckProp = "vendor.novatek.dualdpu.ack";
constexpr const char* kQServiceName = "display.qservice";
constexpr const char* kQServiceDescriptor = "android.display.IQService";

constexpr uint32_t kCmdControlPartialUpdate = 19;
constexpr uint32_t kCmdSetMiDualDpuMode = 210;

constexpr int kServiceRetries = 10;
constexpr auto kServiceRetryDelay = std::chrono::milliseconds(50);

struct PropSnapshot {
    std::string value;
    uint32_t serial = 0;
};

PropSnapshot readProp(const prop_info* pi) {
    PropSnapshot snap;
    __system_property_read_callback(
        pi,
        [](void* cookie, const char* /*name*/, const char* value, uint32_t serial) {
            auto* out = static_cast<PropSnapshot*>(cookie);
            out->value = value ? value : "";
            out->serial = serial;
        },
        &snap);
    return snap;
}

android::status_t callQService(const android::sp<android::IBinder>& binder, uint32_t code,
                               int32_t arg0, int32_t arg1) {
    android::Parcel data;
    android::Parcel reply;
    data.writeInterfaceToken(android::String16(kQServiceDescriptor));
    data.writeInt32(arg0);
    data.writeInt32(arg1);
    return binder->transact(code, data, &reply);
}

android::sp<android::IBinder> getQService() {
    auto sm = android::defaultServiceManager();
    if (!sm) {
        ALOGE("defaultServiceManager returned null on /dev/vndbinder");
        return nullptr;
    }

    for (int i = 0; i < kServiceRetries; ++i) {
        auto binder = sm->checkService(android::String16(kQServiceName));
        if (binder) {
            return binder;
        }
        std::this_thread::sleep_for(kServiceRetryDelay);
    }

    ALOGE("Timed out waiting for %s", kQServiceName);
    return nullptr;
}

void handleRequest(const std::string& req) {
    bool enable = false;
    if (req[0] == '1') {
        enable = true;
    } else if (req[0] == '0') {
        enable = false;
    } else {
        ALOGE("Invalid DualDPU request token: %s", req.c_str());
        android::base::SetProperty(kAckProp, "err:" + req);
        return;
    }

    auto binder = getQService();
    if (!binder) {
        android::base::SetProperty(kAckProp, "err:" + req);
        return;
    }

    android::status_t err1 = android::OK;
    android::status_t err2 = android::OK;
    if (enable) {
        // Disable Partial Update first, then enable DualDPU (arg1=0 is INVERTED: duadpu=1).
        err1 = callQService(binder, kCmdControlPartialUpdate, 0, 0);
        err2 = callQService(binder, kCmdSetMiDualDpuMode, 0, 0);
    } else {
        // Restore DualDPU off first (arg1=1 is INVERTED: duadpu=0), then re-enable PU.
        err1 = callQService(binder, kCmdSetMiDualDpuMode, 0, 1);
        err2 = callQService(binder, kCmdControlPartialUpdate, 0, 1);
    }

    if (err1 == android::OK && err2 == android::OK) {
        android::base::SetProperty(kAckProp, req);
        ALOGI("Applied DualDPU=%d (req=%s)", enable ? 1 : 0, req.c_str());
    } else {
        android::base::SetProperty(kAckProp, "err:" + req);
        ALOGE("Failed DualDPU=%d (req=%s, err1=%d, err2=%d)", enable ? 1 : 0, req.c_str(), err1,
              err2);
    }
}

}  // namespace

int main() {
    android::ProcessState::initWithDriver("/dev/vndbinder");

    if (!android::base::WaitForPropertyCreation(kReqProp)) {
        ALOGE("Failed waiting for property creation: %s", kReqProp);
        return 1;
    }

    const prop_info* pi = __system_property_find(kReqProp);
    if (!pi) {
        ALOGE("Property info missing after creation: %s", kReqProp);
        return 1;
    }

    ALOGI("Listening for %s", kReqProp);
    std::string lastHandled;
    uint32_t waitSerial = 0;
    for (;;) {
        PropSnapshot snap = readProp(pi);
        waitSerial = snap.serial;
        if (!snap.value.empty() && snap.value != lastHandled) {
            handleRequest(snap.value);
            lastHandled = snap.value;
            continue;
        }
        __system_property_wait(pi, waitSerial, &waitSerial, nullptr);
    }

    return 0;
}
