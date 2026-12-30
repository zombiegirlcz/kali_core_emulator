#!/system/bin/sh
# Tlačítko Akce: zapne / vypne hlídač. Magisk pouští akce ve svém busyboxu,
# nhbat potřebuje systémový shell.
MODPATH="${0%/*}"
unset ASH_STANDALONE
/system/bin/sh "$MODPATH/nhbat" prepni
