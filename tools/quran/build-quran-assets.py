#!/usr/bin/env python3
"""
Builds app/src/main/assets/quran/{surahs,reciters}.json -- the offline
snapshot the car Quran screen opens with (the app refreshes the reciter
catalogue live from mp3quran.net when online).

Sources (all free, no key):
  mp3quran.net/api/v3/reciters?language={ar,eng,fr}  reciters + recitation servers
  mp3quran.net/api/v3/suwar?language={ar,fr}         surah names (Arabic / French)
  api.alquran.cloud/v1/surah                          transliteration, meaning, ayah count

Usage: tools/quran/build-quran-assets.py <download-dir>
  where <download-dir> holds rec_ar.json rec_eng.json rec_fr.json
  suwar_ar.json suwar_fr.json surah.json fetched from the URLs above.
"""
import json, os, sys

src = sys.argv[1]
out = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "main", "assets", "quran")
os.makedirs(out, exist_ok=True)

def load(name):
    with open(os.path.join(src, name), encoding="utf-8") as f:
        return json.load(f)

ALL = ",".join(str(i) for i in range(1, 115))

# --- surahs ---
cloud = {s["number"]: s for s in load("surah.json")["data"]}
ar = {s["id"]: s for s in load("suwar_ar.json")["suwar"]}
fr = {s["id"]: s for s in load("suwar_fr.json")["suwar"]}
surahs = []
for n in range(1, 115):
    c = cloud[n]
    surahs.append({
        "n": n,
        "ar": ar[n]["name"].strip(),
        "en": c["englishName"].strip(),
        "meaning": c["englishNameTranslation"].strip(),
        "fr": fr[n]["name"].strip(),
        "ayahs": c["numberOfAyahs"],
        "makki": ar[n]["makkia"] == 1,
    })
with open(os.path.join(out, "surahs.json"), "w", encoding="utf-8") as f:
    json.dump(surahs, f, ensure_ascii=False, separators=(",", ":"))

# --- reciters (names per language, one entry per recitation/moshaf) ---
langs = {"ar": "rec_ar.json", "en": "rec_eng.json", "fr": "rec_fr.json"}
by_lang = {k: {r["id"]: r for r in load(v)["reciters"]} for k, v in langs.items()}
reciters = []
for rid, r in by_lang["ar"].items():
    entry = {"id": rid}
    for k in langs:
        entry[k] = (by_lang[k].get(rid) or r)["name"].strip()
    moshafs = []
    for m in r["moshaf"]:
        mm = {"id": m["id"]}
        for k in langs:
            other = next((x for x in (by_lang[k].get(rid) or r)["moshaf"] if x["id"] == m["id"]), m)
            mm[k] = other["name"].strip()
        mm["s"] = m["server"].strip()
        lst = ",".join(str(int(x)) for x in m["surah_list"].split(",") if x.strip())
        mm["l"] = "all" if lst == ALL else lst
        moshafs.append(mm)
    entry["m"] = moshafs
    reciters.append(entry)
reciters.sort(key=lambda e: e["ar"])
with open(os.path.join(out, "reciters.json"), "w", encoding="utf-8") as f:
    json.dump(reciters, f, ensure_ascii=False, separators=(",", ":"))

print(f"{len(surahs)} surahs, {len(reciters)} reciters -> {os.path.normpath(out)}")
