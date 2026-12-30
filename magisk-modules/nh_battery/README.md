# nh_battery — vlastní limit nabíjení a hlídač baterie

Volitelný Magisk modul (root) **jen pro Redmi Note 10 Pro (sweet), jádro `4.14.190-perf-g7da93debc0ee`**.
Na jiném jádře se `nhbat start` odmítne spustit a `.ko` je nutné sestavit znovu.

## Proč a jak
- Cíl: nabíjet nejvýš 3 až 4 A, i s baterií, která neprojde ověřením čipu DS28E16 (jinak ji jádro omezí na 2 A).
- `nh_battery.ko` (`src/nh_battery.c`) přidá hlas `NH_BATTERY_VOTER` do votable `FCC` (platí nejnižší hlas)
  a změní hodnotu hlasu `BATT_VERIFY_VOTER`. Pevný strop 4 A. Tepelné omezení, JEITA a napětí zůstávají
  beze změny. `rmmod` vrací původní hodnoty.
- `nhbat` je hlídač v shellu (`/system/bin/sh`): při přehřátí zpomalí a pak zastaví nabíjení, loguje a posílá oznámení.
- **Po startu telefonu je vždy vypnuto.** Zapíná ho uživatel tlačítkem Akce (`action.sh` přepíná) nebo z CLI.
  `service.sh` po startu jen uklidí stav. Autostart nepřidávat, je to pojistka proti bootloopu.
- Zamítnuto: přepsat `mi,fcc-batt-unverify-ua` v device tree (nutný flash, riziko bootloopu).

## Ovládání
| Z prootu | Na hostu (`/data/adb/modules/nh_battery/nhbat …`) |
|---|---|
| `nh battery guard [status\|on\|off\|toggle]` | `status`, `start`, `stop`, `prepni` |
| `nh battery limit 3.5` | `limit 3.5` |
| `nh battery stop [80 [60] \| temp 45 \| off]` | `mez [80 [60] \| teplota 45 \| vyp]` |
| `nh battery health [full]` | `zivotnost [mereni]` (`full` napřed změří odpor) |
| `nh battery measure [jmeno]` | `mereni [jmeno]` (asi na půl minuty přeruší nabíjení) |
| `nh battery history` | `historie` |

Nastavení: `/data/adb/nh_battery.conf` (vznikne při prvním zapnutí). Data: `/data/adb/nh_battery/`.

## Konec nabíjení
`STOP_PROCENT` je mez, `START_PROCENT` místo, kde se začne znovu (bez něj o 5 níž). Platí, jen když hlídač běží.
Na mezi telefon s připojeným kabelem jede z baterie (`input_suspend=1`), takže malý rozestup znamená časté
krátké dobíjení. Odpojení kabelu nebo změna meze čekání na `START_PROCENT` zruší.

## Kontrola životnosti
- Verdikt podle kapacity: od 90 % jako nová, od 80 % dobrá, od 70 % opotřebovaná, níž na výměnu.
  Vlastní měření (hlídač ho uloží po nabití aspoň o 40 % v kuse) má přednost před údajem telefonu.
- Cykly, naučenou kapacitu a rozdělení nabíjení (`cycle_counts`, 8 počítadel po 12,5 %) vede telefon, ne baterie.
  Po výměně baterie mohou zůstat staré, proto `health` hlásí rozdíl proti vlastnímu měření od 10 %.
- `bms/soh` se záměrně neukazuje: ovladač tu hodnotu neměří, jen vrací, co do něj zapsal někdo jiný.
- Odhad do 70 % počítá s rovnoměrným úbytkem, je jen orientační.
- Jednou denně se do `mereni.csv` uloží kapacita a cykly (při `health` nebo za běhu hlídače), z toho je řádek Vývoj.

## Na co pozor
- `battery_charging_enabled=0` nabíjení nezastaví, když běží nábojová pumpa bq2597x. Používá se
  `input_suspend=1`; telefon pak jede z baterie.
- Od tepelného stupně 13 (`charge_control_limit`) ovladač pumpu sám vypne a nabíjí se pomalu z 5 V.
- `panic_on_oops=1`: chyba modulu znamená restart. Novou verzi `.ko` načíst nejdřív s `dry_run=1`.

## Sestavení, testy, instalace
`.ko` se nestaví v CI ani na Modalu: potřebuje strom jádra se symvers vytaženými z telefonu
(`/root/rtl88xxau-android`). Po změně `src/` je nutné commitnout i nový `.ko` a navýšit verzi v `module.prop`.

    ARCH=arm64 make -C /root/rtl88xxau-android/ksrc-sweet-r-oss M=$PWD/src CC=gcc HOSTCFLAGS=-fcommon modules
    cp src/nh_battery.ko .
    sh tests/spust.sh                          # testy v shellu telefonu nad falešným sysfs
    python3 ../magiskb.py nh_battery           # zip, instalace v aplikaci Magisk
