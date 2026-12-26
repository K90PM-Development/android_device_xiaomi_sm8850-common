/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "AodNotifier"

#include "AodNotifier.h"

#include <android-base/logging.h>

#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <linux/types.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <unistd.h>

namespace {

constexpr const char* kDispFeatureDevice = "/dev/mi_display/disp_feature";

constexpr __u32 MI_DISP_PRIMARY = 0;
constexpr __u32 MI_DISP_EVENT_POWER = 0;

enum : __u32 {
    DOZE_TO_NORMAL = 0,
    DOZE_BRIGHTNESS_HBM = 1,
    DOZE_BRIGHTNESS_LBM = 2,
};

enum : int {
    MI_DISP_POWER_ON = 0,
    MI_DISP_POWER_LP1 = 1,
    MI_DISP_POWER_LP2 = 2,
    MI_DISP_POWER_STANDBY = 3,
    MI_DISP_POWER_SUSPEND = 4,
    MI_DISP_POWER_OFF = 5,
};

struct disp_base {
    __u32 flag;
    __u32 disp_id;
};

struct disp_doze_brightness_req {
    struct disp_base base;
    __u32 doze_brightness;
};

struct disp_event_req {
    struct disp_base base;
    __u32 type;
};

struct disp_event {
    __s32 disp_id;
    __u32 type;
    __u32 length;
};

#define MI_DISP_IOCTL_SET_DOZE_BRIGHTNESS _IOW('D', 0x02, struct disp_doze_brightness_req)
#define MI_DISP_IOCTL_REGISTER_EVENT _IOW('D', 0x07, struct disp_event_req)

void requestDozeBrightness(int fd, __u32 dozeBrightness) {
    disp_doze_brightness_req req = {
            .base = {.flag = 0, .disp_id = MI_DISP_PRIMARY},
            .doze_brightness = dozeBrightness,
    };
    if (ioctl(fd, MI_DISP_IOCTL_SET_DOZE_BRIGHTNESS, &req) < 0) {
        PLOG(ERROR) << "failed to set doze brightness " << dozeBrightness;
    }
}

class AodSensorCallback : public BnEventQueueCallback {
  public:
    explicit AodSensorCallback(std::shared_ptr<AodState> state) : mState(std::move(state)) {}

    ndk::ScopedAStatus onEvent(const Event& e) override {
        int value = static_cast<int>(getEventValue(e));
        LOG(DEBUG) << "aod: " << value;

        std::lock_guard<std::mutex> lock(mState->mutex);
        if (mState->dispFd.get() < 0 || !mState->inDoze) {
            return ndk::ScopedAStatus::ok();
        }
        requestDozeBrightness(mState->dispFd.get(), (value == 3 || value == 5) ? DOZE_BRIGHTNESS_LBM
                                                                               : DOZE_BRIGHTNESS_HBM);
        return ndk::ScopedAStatus::ok();
    }

  private:
    std::shared_ptr<AodState> mState;
};

}  // namespace

AodNotifier::AodNotifier(std::shared_ptr<ISensorManager> manager)
    : SensorNotifier(std::move(manager)), mState(std::make_shared<AodState>()) {
    if (!initializeSensorQueue("xiaomi.sensor.aod", true,
                               ndk::SharedRefBase::make<AodSensorCallback>(mState))) {
        LOG(ERROR) << "failed to initialize xiaomi.sensor.aod queue";
    }
}

AodNotifier::~AodNotifier() {
    stop();
}

void AodNotifier::notify() {
    int fd = open(kDispFeatureDevice, O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        PLOG(ERROR) << "failed to open " << kDispFeatureDevice;
        std::_Exit(EXIT_FAILURE);
    }

    disp_event_req req = {
            .base = {.flag = 0, .disp_id = MI_DISP_PRIMARY},
            .type = MI_DISP_EVENT_POWER,
    };
    if (ioctl(fd, MI_DISP_IOCTL_REGISTER_EVENT, &req) < 0) {
        PLOG(ERROR) << "failed to register power event";
        close(fd);
        std::_Exit(EXIT_FAILURE);
    }

    {
        std::lock_guard<std::mutex> lock(mState->mutex);
        mState->dispFd.reset(fd);
    }

    pollfd pfds[2] = {
            {.fd = fd, .events = POLLIN},
            {.fd = stopFd(), .events = POLLIN},
    };
    nfds_t nfds = (pfds[1].fd >= 0) ? 2 : 1;

    while (!shouldStop()) {
        int prc = poll(pfds, nfds, -1);
        if (prc < 0) {
            if (errno == EINTR) continue;
            PLOG(ERROR) << "failed to poll " << kDispFeatureDevice;
            break;
        }
        if (nfds == 2 && (pfds[1].revents & POLLIN)) {
            break;
        }
        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            LOG(ERROR) << "poll error on " << kDispFeatureDevice << ", revents=" << pfds[0].revents;
            break;
        }
        if (!(pfds[0].revents & POLLIN)) {
            continue;
        }

        char buf[512];
        ssize_t len = read(fd, buf, sizeof(buf));
        if (len < 0) {
            if (errno == EINTR) continue;
            PLOG(ERROR) << "failed to read display event";
            break;
        }
        if (len == 0) {
            LOG(WARNING) << "EOF reading display event";
            break;
        }

        int power = -1;
        for (ssize_t off = 0; off + static_cast<ssize_t>(sizeof(disp_event)) <= len;) {
            disp_event event;
            std::memcpy(&event, buf + off, sizeof(disp_event));
            if (event.length <= sizeof(disp_event) || off + event.length > len) {
                LOG(ERROR) << "malformed display event, length: " << event.length;
                break;
            }
            if (event.type == MI_DISP_EVENT_POWER) {
                if (event.length < sizeof(disp_event) + sizeof(int)) {
                    LOG(ERROR) << "short power event payload, length: " << event.length;
                } else {
                    std::memcpy(&power, buf + off + sizeof(disp_event), sizeof(int));
                }
            }
            off += event.length;
        }
        if (power < 0) {
            continue;
        }

        LOG(DEBUG) << "display power: " << power;
        switch (power) {
            case MI_DISP_POWER_LP1:
            case MI_DISP_POWER_LP2: {
                {
                    std::lock_guard<std::mutex> lock(mState->mutex);
                    mState->inDoze = true;
                }
                enableSensor(true);
                break;
            }
            case MI_DISP_POWER_ON: {
                {
                    std::lock_guard<std::mutex> lock(mState->mutex);
                    mState->inDoze = false;
                    if (mState->dispFd.get() >= 0) {
                        requestDozeBrightness(mState->dispFd.get(), DOZE_TO_NORMAL);
                    }
                }
                enableSensor(false);
                break;
            }
            case MI_DISP_POWER_STANDBY:
            case MI_DISP_POWER_SUSPEND:
            case MI_DISP_POWER_OFF:
            default: {
                {
                    std::lock_guard<std::mutex> lock(mState->mutex);
                    mState->inDoze = false;
                }
                enableSensor(false);
                break;
            }
        }
    }

    {
        std::lock_guard<std::mutex> lock(mState->mutex);
        mState->inDoze = false;
        mState->dispFd.reset();
    }

    if (!shouldStop()) {
        std::_Exit(EXIT_FAILURE);
    }
}
