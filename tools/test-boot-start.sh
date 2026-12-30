#!/system/bin/sh
# Test startu `boot`: mrtvé záznamy sessions, práva files/ipc, externí svazky.
# Běží na HOSTU (mksh, app UID), z guestu:
#   ashell -c "sh $FILES/nh/distro/<distro>/root/<repo>/tools/test-boot-start.sh"
# Env: BOOT=<cesta k boot> (default: assets/usr/bin/boot vedle tohoto skriptu),
#      DISTRO=kali|parrot (default: první nainstalované).
# Stav (nh/sessions, ipc, tmp) je v dočasném FILES_DIR — živých sessions se test
# nedotkne; z reálné appky používá jen rootfs (symlink) a usr/.

REAL=${REAL_FILES_DIR:-/data/user/0/com.linux_core/files}
HERE=${0%/*}
BOOT=${BOOT:-$HERE/../app/src/main/assets/usr/bin/boot}
if [ -z "$DISTRO" ]; then
    for d in kali parrot; do [ -d "$REAL/nh/distro/$d" ] && { DISTRO=$d; break; }; done
fi
[ -n "$DISTRO" ] || { echo "žádné distro"; exit 2; }

T=$REAL/tmp/test-boot-start.$$
mkdir -p "$T/nh/distro" "$T/nh/sessions" "$T/ipc/sessions" "$T/tmp" "$T/share"
ln -s "$REAL/nh/distro/$DISTRO" "$T/nh/distro/$DISTRO"
cleanup() {
    chmod 700 "$T/ipc" "$T/ipc/sessions" 2>/dev/null
    rm -f "$T/nh/distro/$DISTRO"      # symlink první, ať rm -r nikdy nevidí rootfs
    [ -L "$T/nh/distro/$DISTRO" ] || rm -rf "$T"
}
trap cleanup EXIT

PASS=0 FAIL=0
check() { # <popis> <očekávané> <skutečné>
    if [ "$2" = "$3" ]; then PASS=$((PASS+1)); echo "PASS $1"
    else FAIL=$((FAIL+1)); echo "FAIL $1: čekáno [$2], je [$3]"; fi
}
B() { # <NH_MOUNT_STORAGE> <args boot…>
    local s="$1"; shift
    FILES_DIR="$T" PREFIX="$REAL/usr" NH_ENV_FROM_APP=1 NH_ISOLATED=0 NH_MINIMAL=0 \
        NH_FAKE_SYS=0 NH_MOUNT_STORAGE="$s" timeout 15 sh "$BOOT" "$@" 2>/dev/null
}
dead() { echo 999999 > "$T/nh/sessions/$1.pid"; echo x > "$T/nh/sessions/$1.info"; }

echo "== boot=$BOOT distro=$DISTRO"

# 1: files/ipc s módem 000 + mrtvé záznamy → naskočí hned napoprvé
dead dead.1; dead dead.2; chmod 000 "$T/ipc"
check "1 start na 1. pokus (ipc 000, 2 mrtvé sessions)" ok "$(B 0 "$DISTRO" -- "echo ok")"
check "1 ipc opraveno na 700" 700 "$(stat -c %a "$T/ipc")"
check "1 mrtvé záznamy uklizené" 0 "$(ls "$T/nh/sessions" | grep -c '^dead\.')"

# 2: úklid nejde provést vůbec → start stejně nesmí spadnout
mkdir -p "$T/ipc/sessions/dead.3"; dead dead.3; chmod 500 "$T/ipc/sessions"
check "2 start i při neúspěšném úklidu" ok "$(B 0 "$DISTRO" -- "echo ok")"
chmod 700 "$T/ipc/sessions"

# 3: externí svazky (SD karta / USB)
VOLS=$(awk '$2 ~ /^\/storage\/[^\/]+$/ && $2 != "/storage/emulated" && $2 != "/storage/self" {print $2}' \
    /proc/self/mounts | sort -u)
if [ -z "$VOLS" ]; then
    echo "SKIP 3 žádný externí svazek není připojený"
else
    for v in $VOLS; do
        check "3 $v v guestu (Shared Storage zap.)" "$(ls "$v" | wc -l)" "$(B 1 "$DISTRO" -- "ls $v | wc -l")"
        check "3 $v zapisovatelný" yes "$(B 1 "$DISTRO" -- "[ -w $v ] && echo yes")"
        check "3 ls /storage ukáže ${v##*/}" "${v##*/}" "$(B 1 "$DISTRO" -- "ls /storage | grep -x ${v##*/}")"
        check "3 $v skrytý (Shared Storage vyp.)" none "$(B 0 "$DISTRO" -- "ls $v >/dev/null 2>&1 && echo leak || echo none")"
        check "3 $v skrytý v módu -i" none "$(B 1 -i "$DISTRO" -- "ls $v >/dev/null 2>&1 && echo leak || echo none")"
    done
fi
check "3 /sdcard dál funguje" yes "$(B 1 "$DISTRO" -- "ls /sdcard/Download >/dev/null 2>&1 && echo yes")"

echo "== PASS=$PASS FAIL=$FAIL"
[ "$FAIL" = 0 ]
