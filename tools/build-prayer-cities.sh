#!/bin/sh
# Regenerates the offline prayer-city assets from Salatuk's bundled database
# (see ~/project/salatuk/REPORT.md). Output:
#   app/src/main/assets/prayer/cities.bin (gzip; not named .gz because AGP unpacks .gz assets)  en \t ar \t fr(empty if == en) \t lat \t lon \t cc \t alt \t tz
#   app/src/main/assets/prayer/countries.tsv  cc \t en \t ar \t fr
# Usage: tools/build-prayer-cities.sh [path/to/SalatukDB.db]
set -eu
DB=${1:-$HOME/project/salatuk/db/SalatukDB.db}
OUT=$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/prayer
mkdir -p "$OUT"
clean() { echo "replace(replace(replace(ifnull($1,''),char(9),' '),char(10),' '),char(13),' ')"; }
sqlite3 -separator "$(printf '\t')" "$DB" "
  SELECT $(clean city_name), $(clean city_name_ar),
         CASE WHEN city_name_fr = city_name THEN '' ELSE $(clean city_name_fr) END,
         round(latitude, 5), round(longitude, 5), country_code, ifnull(altitude, 0), timezone
  FROM cities WHERE timezone IS NOT NULL AND timezone <> '' ORDER BY id" | gzip -9 -n > "$OUT/cities.bin"
sqlite3 -separator "$(printf '\t')" "$DB" "
  SELECT country_code, $(clean country_name), $(clean country_name_ar), $(clean country_name_fr)
  FROM countries ORDER BY country_code" > "$OUT/countries.tsv"
ls -l "$OUT"
