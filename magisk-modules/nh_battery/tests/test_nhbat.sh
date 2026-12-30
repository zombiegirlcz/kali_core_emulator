# Spouští se v /system/bin/sh; před ním je vložený nhbat s NHBAT_LIB=1.
OK=0; ZLE=0
je() { if [ "$2" = "$3" ]; then OK=$((OK+1)); else ZLE=$((ZLE+1)); echo "CHYBA $1: čekám '$3', je '$2'"; fi; }
# prevod
for p in 3.5:3500 3,5:3500 4:4000 0.5:500 3.05:3050 3.125:3125 03.0:3000; do je "na_ma $p" "$(na_ma ${p%%:*})" ${p##*:}; done
for p in "" . 3. .5 -1 abc 3.5.1 1e3 '3;id' 999999999999; do na_ma "$p" >/dev/null && r=prijato || r=odmitnuto; je "na_ma '$p'" $r odmitnuto; done
# konfigurace
nova_konf; nacti_konf; je "vzor konf" "$LIMIT_MA $NEOV_MA $T_ZPOMAL $T_STOP $STOP_PROC $UPOZ|$CHYBY" "3500 3000 42 45 100 ano|"
printf 'LIMIT_A = 3,2 # x\r\nSTOP_PROCENT=80\nUPOZORNENI=ne' > $KONF; nacti_konf; je "mezery/carka/CRLF/bez konce" "$LIMIT_MA $STOP_PROC $UPOZ|$CHYBY" "3200 80 ne|"
echo 'LIMIT_A=6' > $KONF; nacti_konf; je "6 A odmitnuto" "$LIMIT_MA" 3500; [ -n "$CHYBY" ]; je "hlasi chybu" $? 0
echo 'LIMIT_A=$(touch '$DIR'/hack)' > $KONF; nacti_konf; [ -e $DIR/hack ]; je "nic se nespusti" $? 1
printf 'TEPLOTA_ZPOMAL=46\nTEPLOTA_STOP=44\n' > $KONF; nacti_konf; je "prohozene teploty" "$T_ZPOMAL $T_STOP" "42 45"
echo 'NESMYSL=1' > $KONF; nacti_konf; case "$CHYBY" in *NESMYSL*) r=0;; *) r=1;; esac; je "neznama polozka" $r 0
# rozhodovani s hysterezi
rm $KONF; nacti_konf; S_TEPLO=0 S_ZPOMAL=0 S_PLNO=0
P=; for t in 380 419 420 449 450 430 400 399 390; do rozhodni $t 50; P="$P $S_TEPLO$S_ZPOMAL"; done
je "teploty" "$P" " 00 00 01 01 11 11 11 00 00"
STOP_PROC=80; P=; for s in 79 80 79 76 75 78 80; do rozhodni 300 $s; P="$P$S_PLNO"; done; je "procenta" "$P" 0111001
rozhodni "" 50; je "vadne cidlo zpomali" "$S_ZPOMAL$S_CIDLO" 11
# cely krok nad falesnym sysfs
mkdir -p $PS/battery $PS/bms $MOD; BEZ_OZNAMENI=1
S_TEPLO=0 S_ZPOMAL=0 S_PLNO=0 S_VYPNUTO=0 OV_MIN= M_BEZI=0
n() { echo "$2" > $1; }
n $PS/battery/capacity 50; n $PS/battery/status Charging; n $PS/battery/current_now -2000000; n $PS/battery/voltage_now 3900000
n $PS/bms/authentic 1; n $PS/battery/input_suspend 0; n $MOD/limit_ma 1; n $MOD/unverified_ma 1
s() { n $PS/battery/temp $1; krok; echo "$(cat $MOD/limit_ma) $(cat $MOD/unverified_ma) $(cat $PS/battery/input_suspend)" > $DIR/r; R=$(cat $DIR/r); }
s 360; je "krok 36" "$R" "3500 3000 0"
s 425; je "krok 42.5" "$R" "2000 2000 0"
s 455; je "krok 45.5" "$R" "2000 2000 1"
s 410; je "krok 41 stale stop" "$R" "2000 2000 1"
s 395; je "krok 39.5 obnova" "$R" "3500 3000 0"
[ -e $ZNACKA ]; je "znacka smazana" $? 1
n $PS/battery/input_suspend 1; s 360; je "cizi vypnuti necha" "$R" "3500 3000 1"
n $PS/battery/input_suspend 0; n $PS/bms/authentic 0; s 360; grep -q "neprošla ověřením" $DIR/udalosti.log; je "hlasi neoverenou" $? 0
s 455; [ -e $ZNACKA ]; je "znacka existuje" $? 0
uklid; je "uklid zapne nabijeni" "$(cat $PS/battery/input_suspend)" 0
n $PS/battery/input_suspend 1; : > $ZNACKA; S_VYPNUTO=1; S_TEPLO=0; s 360; je "obnova po padu" "$R" "3500 3000 0"; s 455
p_limit 2.5 >/dev/null; je "p_limit" "$(grep ^LIMIT_A $KONF | cut -c1-11)|$(cat $MOD/limit_ma)" "LIMIT_A=2.5|2000"
p_limit 5 >/dev/null; je "p_limit 5 odmitnut" $? 1; grep -q '^LIMIT_A=2.5' $KONF; je "konf beze zmeny" $? 0
# mereni kapacity: 40->100 %, 2000 mA, 5400 s = 3000 mAh na 60 % => 5000 mAh
M_BEZI=0; c=1000; mer_nabijeni Charging 40 -2000 $c; k=0
while [ $k -lt 180 ]; do k=$((k+1)); c=$((c+30)); mer_nabijeni Charging $((40+k/3)) -2000 $c; done
mer_nabijeni Full 100 0 $((c+5)); je "kapacita" "$(cut -d, -f3,4,6 $MER)" "kapacita,5000,plne 40-100 %"
M_BEZI=0; mer_nabijeni Charging 40 -2000 0; mer_nabijeni Charging 90 -2000 900; mer_nabijeni Discharging 90 500 905; je "mezera se nepocita" "$(wc -l < $MER | tr -d ' ')" 1
# popis v Magisku a chování po startu telefonu
printf 'id=x\ndescription=[VYPNUTO] Popis [neco] dal\n' > $PROG/module.prop
popis ZAPNUTO; je "popis" "$(tail -1 $PROG/module.prop)" "description=[ZAPNUTO] Popis [neco] dal"
echo 999999 > $PIDF; : > $ZNACKA; p_po_startu
ls $PIDF $ZNACKA >/dev/null 2>&1; je "po startu uklizeno" $? 1
je "po startu vypnuto" "$(tail -1 $PROG/module.prop)" "description=[VYPNUTO] Popis [neco] dal"
je "po startu nic nebezi" "$(pid_hlidace)" ""
# prepinac
(p_start() { echo START; }; p_stop() { echo STOP; }; p_status() { :; }; pid_hlidace() { echo $FAKE; }
 FAKE=; a=$(p_prepni | head -1); FAKE=5; b=$(p_prepni); echo "$a $b" > $DIR/r); je "prepinac" "$(cat $DIR/r)" "START STOP"
echo "testy: $OK v pořádku, $ZLE chyb"; [ $ZLE = 0 ]
