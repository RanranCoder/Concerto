#!/bin/sh
set -eu

# Keep conversion before the Java caller's 20 s fallback, including the kill grace period.
exec timeout --kill-after=2s 16s \
    prlimit --as=1073741824 --fsize=16777216 --cpu=12 --core=0 -- "$@"
