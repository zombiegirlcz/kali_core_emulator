#!/bin/sh
# test-nh-battery.sh: `nh battery …` nad falešným ashell. Telefonu se nedotkne.
NH="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/nh"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
OK=0; ZLE=0
printf '#!/bin/sh\nprintf "%%s\\n" "$*" >> "%s/volani"\nexit ${FAKE_RC:-0}\n' "$T" > "$T/ashell"
printf '#!/bin/sh\necho "{\\"percentage\\":50,\\"status\\":\\"charging\\"}"\n' > "$T/curl"
chmod 755 "$T/ashell" "$T/curl"
spust() { : > "$T/volani"; PATH="$T:$PATH" sh "$NH" "$@" > "$T/out" 2>&1; RC=$?; }
je() { if [ "$2" = "$3" ]; then OK=$((OK+1)); else ZLE=$((ZLE+1)); echo "CHYBA $1: čekám '$3', je '$2'"; fi; }
vola() { popis=$1; cekam=$2; shift 2; spust "$@"; je "$popis" "$(grep -oE 'nhbat [a-z]+.*; else' "$T/volani" | sed 's/; else$//')" "$cekam"; }

vola "guard bez akce" "nhbat status" battery guard
vola "guard on" "nhbat start" battery guard on
vola "guard off" "nhbat stop" sys battery guard off
vola "guard toggle" "nhbat prepni" system bat guard toggle
vola "limit" "nhbat limit 3.5" battery limit 3.5
vola "limit s čárkou" "nhbat limit 3,5" bat limit 3,5
vola "measure" "nhbat mereni" battery measure
vola "measure jméno" "nhbat mereni nova" battery measure nova
vola "history" "nhbat historie" battery history
vola "stop výpis" "nhbat mez" sys battery stop
vola "stop 80" "nhbat mez 80" sys battery stop 80
vola "stop 80%" "nhbat mez 80" battery stop 80%
vola "stop 80 60" "nhbat mez 80 60" battery stop 80 60
vola "stop off" "nhbat mez vyp" battery stop off
vola "stop temp" "nhbat mez teplota 45" battery stop temp 45
vola "health" "nhbat zivotnost" sys battery health
vola "health full" "nhbat zivotnost mereni" battery health full

for a in '3;id' '3 4' "3'" '$(id)' '3"' ''; do
    spust battery limit "$a"; je "limit '$a' odmítnut" "$([ $RC -ne 0 ] && [ ! -s "$T/volani" ] && echo ano)" ano
done
for a in "80 60 5" "temp" "temp 45 5" "off 5" '80 3;id' '$(id)'; do
    spust battery stop $a; je "stop $a odmítnut" "$([ $RC -ne 0 ] && [ ! -s "$T/volani" ] && echo ano)" ano
done
spust battery health nesmysl; je "health nesmysl" "$RC|$(cat "$T/volani")" "1|"
spust battery guard nesmysl; je "neznámá akce" "$RC|$(cat "$T/volani")" "1|"
spust battery nesmysl; je "neznámý podpříkaz" "$RC|$(cat "$T/volani")" "1|"
for c in "battery" "sys battery" "system bat"; do
    spust $c; je "$c = původní výpis bez rootu" "$(grep -c '50%' "$T/out")|$(cat "$T/volani")" "1|"
done
FAKE_RC=3; export FAKE_RC; spust battery guard; je "návratový kód se předá" "$RC" 3; unset FAKE_RC
spust help battery; je "nápověda" "$(grep -c 'guard' "$T/out" | sed 's/^[1-9].*/ano/')|$(cat "$T/volani")" "ano|"
echo "nh battery: $OK v pořádku, $ZLE chyb"; [ $ZLE -eq 0 ]
