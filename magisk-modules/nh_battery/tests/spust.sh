#!/bin/sh
# Pustí testy v /system/bin/sh telefonu nad falešným sysfs, baterie se nedotkne.
cd "$(dirname "$0")/.." || exit 1
{ echo 'T=$(mktemp -d /data/local/tmp/nhbat.XXXXXX); NHBAT_LIB=1 PROG=$T/p DIR=$T/d KONF=$T/konf PS=$T/ps MOD=$T/mod; mkdir -p $DIR $PROG'
  cat nhbat tests/test_nhbat.sh; echo 'rm -rf "$T"'; } | ashell -c "su -c 'sh -s'"
