/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <aidl/android/frameworks/sensorservice/BnEventQueueCallback.h>
#include <aidl/android/frameworks/sensorservice/ISensorManager.h>

#include <android-base/unique_fd.h>

#include <atomic>
#include <memory>
#include <string>
#include <thread>

using ::aidl::android::frameworks::sensorservice::BnEventQueueCallback;
using ::aidl::android::frameworks::sensorservice::IEventQueue;
using ::aidl::android::frameworks::sensorservice::IEventQueueCallback;
using ::aidl::android::frameworks::sensorservice::ISensorManager;
using ::aidl::android::hardware::sensors::Event;

class SensorNotifier {
  public:
    SensorNotifier(std::shared_ptr<ISensorManager> manager);
    virtual ~SensorNotifier();

    bool activate();
    void stop();

  protected:
    bool initializeSensorQueue(const std::string& typeAsString, bool wakeup,
                               std::shared_ptr<IEventQueueCallback> callback);
    void enableSensor(bool enable);
    bool shouldStop() const { return mStop.load(); }
    int stopFd() const { return mStopEventFd.get(); }
    virtual void notify() = 0;

    std::shared_ptr<IEventQueue> mQueue;
    int32_t mSensorHandle = -1;

  private:
    std::shared_ptr<ISensorManager> mManager;
    std::thread mThread;
    std::atomic<bool> mEnabled{false};
    std::atomic<bool> mStop{false};
    android::base::unique_fd mStopEventFd;
};

float getEventValue(const Event& e);
