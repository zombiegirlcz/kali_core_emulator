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
STOP_PROC=80 START_PROC=75; P=; for s in 79 80 79 76 75 78 80; do rozhodni 300 $s; P="$P$S_PLNO"; done; je "procenta" "$P" 0111001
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
# mez nabijeni: STOP_PROCENT / START_PROCENT
konf() { printf "$1" > $KONF; nacti_konf; }
konf 'STOP_PROCENT=80'; je "start vychozi o 5 niz" "$STOP_PROC $START_PROC|$CHYBY" "80 75|"
konf 'STOP_PROCENT=80\nSTART_PROCENT=60\n'; je "start vlastni" "$STOP_PROC $START_PROC|$CHYBY" "80 60|"
konf 'START_PROCENT=60\nSTOP_PROCENT=80\n'; je "na poradi radku nezalezi" "$STOP_PROC $START_PROC|$CHYBY" "80 60|"
for p in 79 80 90 19 abc ""; do konf "STOP_PROCENT=80\nSTART_PROCENT=$p\n"; je "start '$p' odmitnut" "$START_PROC $([ -n "$CHYBY" ] && echo chyba)" "75 chyba"; done
konf 'START_PROCENT=98\n'; je "bez meze se start neresi" "$STOP_PROC|$CHYBY" "100|"
konf 'STOP_PROCENT=80\nSTART_PROCENT=60\n'; S_PLNO=0 S_TEPLO=0 S_ZPOMAL=0
P=; for s in 79 80 75 61 60 79; do rozhodni 300 $s; P="$P$S_PLNO"; done; je "drzi az na 60" "$P" 011100
z() { grep -c "$1" $KONF; }
rm $KONF; p_mez 80 >/dev/null; nacti_konf; je "p_mez 80" "$STOP_PROC $START_PROC|$CHYBY" "80 75|"
p_mez 70 55 >/dev/null; nacti_konf; je "p_mez 70 55" "$STOP_PROC $START_PROC|$CHYBY" "70 55|"
je "bez zdvojenych radku" "$(z 'STOP_PROCENT=')$(z 'START_PROCENT=')" 11
p_mez 90 >/dev/null; nacti_konf; je "samotne cislo vrati vychozi start" "$STOP_PROC $START_PROC|$CHYBY" "90 85|"
p_mez vyp >/dev/null; nacti_konf; je "p_mez vyp" "$STOP_PROC|$CHYBY" "100|"
cp $KONF $DIR/pred
for a in 49 101 abc 8.5 "80 79" "80 85" "80 19" "80 x" "teplota" "teplota 34" "teplota 49" "teplota x" "80 60 5" "vyp 5"; do
  p_mez $a >/dev/null; r=$?; cmp -s $KONF $DIR/pred || r=zmenilo; je "p_mez '$a' odmitnut" $r 1; done
p_mez teplota 46 >/dev/null; nacti_konf; je "teplota 46" "$T_ZPOMAL $T_STOP|$CHYBY" "42 46|"
p_mez teplota 40 >/dev/null; nacti_konf; je "teplota 40 posune i zpomaleni" "$T_ZPOMAL $T_STOP|$CHYBY" "37 40|"
p_mez 80 >/dev/null; p_mez > $DIR/r; je "vypis meze" "$(grep -c '80 %.*75 %' $DIR/r)$(grep -c '40 °C' $DIR/r)" 11
printf 'LIMIT_A = 3 # muj\n# LIMIT_A je proud\nSTOP_PROCENT = 90 # x' > $KONF; p_mez 80 60 >/dev/null; nacti_konf
je "rucne psany soubor" "$LIMIT_MA $STOP_PROC $START_PROC|$CHYBY|$(z 'muj')$(z '^# LIMIT_A je proud')$(z '# x')" "3000 80 60||111"
printf 'STOP_PROCENT=90' > $KONF; p_limit 3 >/dev/null; nacti_konf; je "limit do souboru bez konce radku" "$LIMIT_MA $STOP_PROC|$CHYBY" "3000 90|"
# mez v celem kroku: posunuti meze za behu a jedno oznameni na jedno zapojeni
mkdir -p $PS/usb; rm $KONF; rm -f $DIR/udalosti.log; S_TEPLO=0 S_ZPOMAL=0 S_PLNO=0 S_VYPNUTO=0 MEZ_MIN= CHYBY_MIN= M_BEZI=0
n $PS/bms/authentic 1; n $PS/usb/present 1; n $PS/battery/input_suspend 0; n $PS/battery/status Charging
p() { n $PS/battery/capacity $1; n $PS/battery/status $2; s 300; R=${R##* }; }
p_mez 80 >/dev/null; p 79 Charging; je "79 nabiji" $R 0; p 80 Charging; je "80 stoji" $R 1; p 76 Discharging; je "76 stoji" $R 1
p_mez 90 85 >/dev/null; p 86 Discharging; je "vyssi mez plati hned" $R 0
p_mez 80 >/dev/null; p 81 Charging; p 75 Discharging; je "75 zase nabiji" $R 0; p 80 Charging
je "oznameni jen jednou" "$(grep -c 'Nabito na 80 %' $DIR/udalosti.log)" 1
n $PS/usb/present 0; p 74 Discharging; n $PS/usb/present 1; p 80 Charging; je "po novem zapojeni znovu" "$(grep -c 'Nabito na 80 %' $DIR/udalosti.log)" 2
n $PS/usb/present 0; p 80 Discharging; p 79 Discharging; n $PS/usb/present 1; p 78 Discharging; je "odpojeno na 80, zapojeno na 78 nabiji" $R 0; p 80 Charging
p_mez vyp >/dev/null; p 81 Discharging; je "vypnuta mez pusti nabijeni" $R 0
# zivotnost
b() { n $PS/bms/charge_full "$1"; n $PS/bms/charge_full_design 5020000; n $PS/bms/cycle_count $2; }
b 3932000 852; n $PS/bms/battery_type K6_nvt_5020mah; n $PS/bms/cycle_counts "343 936 1216 1245 1125 915 661 378 "
rm -f $MER $LOG $LOG.1; echo stara > $DIR/baterie
ma() { je "$1" "$(grep -c -- "$2" $DIR/r)" "${3:-1}"; }
p_zivotnost > $DIR/r; je "zivotnost rc" $? 0
ma "kapacita" '3932 z 5020 mAh (78 %)'; ma "cykly" '852'; ma "ztrata na cyklus" '1\.28 mAh'; ma "verdikt 78" 'OPOTŘEBOVANÁ'
ma "odhad cyklu na 70 %" 'za 327 cyklů'; ma "nejcasteji 25-62" '25–62 %'; ma "odpor nezmeren" 'nh battery health full'
je "zaznam jednou denne" "$(p_zivotnost >/dev/null; grep -c ',stara,zivotnost,3932,mAh,852 cyklu' $MER)" 1
v() { b "$1" ${2:-100}; rm -f $MER; p_zivotnost > $DIR/r; }
v 4900000; ma "98 %" 'JAKO NOVÁ'; v 4518000; ma "90 %" 'JAKO NOVÁ'; v 4517000; ma "89 %" 'DOBRÁ'; v 4016000; ma "80 %" 'DOBRÁ'
v 4015000; ma "79 %" 'OPOTŘEBOVANÁ'; v 3514000; ma "70 %" 'OPOTŘEBOVANÁ'; v 3513000; ma "69 %" 'NA VÝMĚNU'; ma "pod 70 uz neodhaduje" 'Odhad' 0
v 5020000 0; ma "nova bez cyklu" 'JAKO NOVÁ'; ma "nedeli nulou" 'za cyklus' 0
v "" 852; je "bez kapacity rc" $? 1; je "bez kapacity nic nezapise" "$([ -e $MER ] && echo zapsal)" ""
b 3932000 900; { echo '2026-01-01 10:00:00,stara,odpor,80,mOhm,50 % 30 C'; echo '2026-12-01 10:00:00,stara,odpor,130,mOhm,50 % 30 C'
  echo '2026-01-01 10:00:00,stara,zivotnost,4100,mAh,800 cyklu'; echo '2026-12-02 10:00:00,stara,kapacita,3400,mAh,plne 30-100 %'; echo '2026-12-03 10:00:00,jina,odpor,55,mOhm,50 % 30 C'; } > $MER
p_zivotnost > $DIR/r; ma "vlastni mereni ma prednost" '3400 mAh (67 %)'; ma "verdikt z vlastniho" 'NA VÝMĚNU'
ma "odpor posledni a narust" '130 mΩ.*o 62 %'; ma "vyvoj" '4100.*3932 mAh.*100 cyklů'; ma "telefon a mereni se lisi" 'liší' 1; ma "cizi baterie se neplete" '55 mΩ' 0
{ echo "cas,stav,procenta,teplota_dC,proud_mA,napeti_mV,overena,modul"; echo "x,Charging,50,300,-1,1,1,"; echo "x,Charging,50,410,-1,1,1,"; echo "x,Discharging,50,460,1,1,1,"; } > $LOG
p_zivotnost > $DIR/r; ma "teplota z logu" 'průměr 35 °C, nejvýš 41 °C'
n $PS/bms/authentic 0; p_zivotnost > $DIR/r; ma "neoverena" 'NEPROŠLA'; n $PS/bms/authentic 1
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
