/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <android-base/unique_fd.h>

#include <memory>
#include <mutex>

#include "SensorNotifier.h"

struct AodState {
    std::mutex mutex;
    bool inDoze = false;
    android::base::unique_fd dispFd;
};

class AodNotifier : public SensorNotifier {
  public:
    AodNotifier(std::shared_ptr<ISensorManager> manager);
    ~AodNotifier() override;

  protected:
    void notify() override;

  private:
    std::shared_ptr<AodState> mState;
};
