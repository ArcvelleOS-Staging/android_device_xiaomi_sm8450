/*
 * SPDX-FileCopyrightText: (C) 2025 Paranoid Android
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "CameraProviderExtension"

#include "CameraProviderExtension.h"
#include <array>
#include <cerrno>
#include <iterator>
#include <android-base/file.h>
#include <android-base/logging.h>
#include <android-base/parseint.h>
#include <android-base/strings.h>

using ::android::base::ReadFileToString;
using ::android::base::WriteStringToFile;

// CameraProviderManager serializes torch calls with mInterfaceMutex.
static bool sTorchEnabled;

static const std::string kTorchBrightnessNodes[] = {
        "/sys/class/leds/led:torch_0/brightness",
        "/sys/class/leds/led:torch_1/brightness",
        "/sys/class/leds/led:torch_2/brightness",
        "/sys/class/leds/led:torch_3/brightness",
};

bool supportsTorchStrengthControlExt() {
    return true;
}

bool supportsSetTorchModeExt() {
    return false;
}

int32_t getTorchDefaultStrengthLevelExt() {
    return 65;
}

int32_t getTorchMaxStrengthLevelExt() {
    // Hardware limit is 500, however we limit to 300 for safety reasons.
    return 300;
}

// Return zero for a missing node and -1 for a read error.
static int32_t readTorchLevel(const std::string& node) {
    std::string text;
    if (!ReadFileToString(node, &text, true)) return errno == ENOENT ? 0 : -1;

    // Writing zero would detach the camera trigger.
    int32_t level;
    if (android::base::ParseInt(android::base::Trim(text), &level, 1,
                                getTorchMaxStrengthLevelExt())) {
        return level;
    }
    return getTorchDefaultStrengthLevelExt();
}

int32_t getTorchStrengthLevelExt() {
    const auto level = sTorchEnabled ? readTorchLevel(kTorchBrightnessNodes[0]) : 0;
    return level > 0 ? level : getTorchDefaultStrengthLevelExt();
}

static bool writeTorchLevel(const std::string& node, const std::string& value) {
    // Retry a failed write once.
    return WriteStringToFile(value, node, true) || WriteStringToFile(value, node, true);
}

void setTorchStrengthLevelExt(int32_t torchStrength, bool enabled) {
    sTorchEnabled = enabled;
    if (!enabled) return;

    // The PMIC can average paired LEDs after each write. Snapshot them first.
    std::array<int32_t, std::size(kTorchBrightnessNodes)> previous{};
    for (size_t i = 0; i < previous.size(); ++i) {
        previous[i] = readTorchLevel(kTorchBrightnessNodes[i]);
        if (previous[i] < 0 || (i == 0 && previous[i] == 0)) {
            LOG(ERROR) << "Cannot read torch brightness on " << kTorchBrightnessNodes[i];
            return;
        }
    }

    const auto value = std::to_string(torchStrength);
    for (size_t i = 0; i < previous.size(); ++i) {
        if (!previous[i]) continue;  // Optional LED absent on this device.
        if (writeTorchLevel(kTorchBrightnessNodes[i], value)) continue;

        LOG(ERROR) << "Failed to set torch brightness on " << kTorchBrightnessNodes[i];
        for (size_t j = 0; j < i; ++j) {
            const auto& node = kTorchBrightnessNodes[j];
            if (previous[j] && !writeTorchLevel(node, std::to_string(previous[j]))) {
                LOG(ERROR) << "Failed to restore torch brightness on " << node;
            }
        }
        return;
    }
}

void setTorchModeExt(bool enabled) {
    LOG(DEBUG) << "setTorchModeExt(" << enabled << ")";
    // noop
}
