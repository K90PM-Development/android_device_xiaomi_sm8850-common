/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <atomic>
#include <memory>

#include "SensorNotifier.h"

class AodNotifier : public SensorNotifier {
  public:
    AodNotifier(std::shared_ptr<ISensorManager> manager);

  protected:
    void notify() override;

  private:
    std::shared_ptr<std::atomic<bool>> mInDoze;
};
