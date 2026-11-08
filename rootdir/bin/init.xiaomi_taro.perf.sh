#!/vendor/bin/sh
#
# Copyright (C) 2024 Paranoid Android
# SPDX-License-Identifier: Apache-2.0
#

# Clamp RT thread uclamp min to 12.5% (128/1024)
if [ -f /proc/sys/kernel/sched_util_clamp_min_rt_default ]; then
    echo 128 > /proc/sys/kernel/sched_util_clamp_min_rt_default
fi
