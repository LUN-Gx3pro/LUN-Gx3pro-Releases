#!/usr/bin/env python3
"""التحقق من منطق مفككات TPMS على حزم حقيقية ملتقطة من حساسات فعلية.

الحزم مأخوذة من اختبارات مشروع TPMS-advanced (Apache-2.0).
شغّل: python3 tools/verify_parsers.py
"""
import struct

PSI_PER_KPA = 0.1450377


def parse_pecham(raw: bytes):
    # الاسم BR، البيانات في 10..14
    battery_v = raw[11] / 10
    temp_c = raw[12]
    pressure_psi = (((raw[13] << 8) | raw[14]) - 145) // 10  # قسمة صحيحة كما في المرجع
    return pressure_psi / PSI_PER_KPA, temp_c, battery_v


def parse_bekubee(data: bytes):
    battery_v = data[0] * 0.01 + 1.22
    temp_c = data[1] - 50
    pressure_kpa = ((data[2] << 8) | data[3]) - 100
    sensor_id = data[4] | (data[5] << 8) | (data[6] << 16)
    return pressure_kpa, temp_c, battery_v, sensor_id


def parse_wicarlink(raw: bytes):
    battery_v = raw[11] * 0.01 + 1.22
    raw_pressure = raw[12] + (256 if raw[17] == 1 else 0)
    pressure_kpa = raw_pressure * 3.144
    temp_c = raw[13] - 55
    sensor_id = raw[23] | (raw[24] << 8) | (raw[25] << 16)
    return pressure_kpa, temp_c, battery_v, sensor_id


def parse_sysgration(data: bytes):
    assert data[1] == 0xEA and data[2] == 0xCA
    wheel = {0x80: "FL", 0x81: "FR", 0x82: "RL", 0x83: "RR"}[data[0]]
    pressure_kpa = struct.unpack("<i", data[6:10])[0] / 1000
    temp_c = struct.unpack("<i", data[10:14])[0] / 100
    return pressure_kpa, temp_c, data[14], wheel


def check(name, got, expected, tol=1.5):
    ok = all(abs(g - e) <= tol if isinstance(e, (int, float)) else g == e
             for g, e in zip(got, expected))
    print(f"{'OK ' if ok else 'FAIL'} {name}: got={got} expected≈{expected}")
    assert ok, name


# Pecham BR — حزم حقيقية، القيم المتوقعة من اختبارات المشروع المرجعي
check("pecham-1", parse_pecham(bytes.fromhex("0303A5270308425208FF101B0F026AB017")),
      (324.1, 15, 2.7))
check("pecham-2", parse_pecham(bytes.fromhex("0303A5270308425208FF801C12022B5593")),
      (282.7, 18, 2.8))
check("pecham-3", parse_pecham(bytes.fromhex("0303A5270308425208FF401C1400921A7F")),
      (0.0, 20, 2.8))
check("pecham-4", parse_pecham(bytes.fromhex("0303a5270308425208ff28201a01032fec")),
      (75.8, 26, 3.2))

# Bekubee HRTPMS — حزمة ملتقطة حياً من حساس فعلي
check("bekubee-1", parse_bekubee(bytes.fromhex("AF4500A7002D56A8B4")),
      (67, 19, 2.97, 5647616))
check("bekubee-2", parse_bekubee(bytes.fromhex("AF440089002D56087B")),
      (37, 18, 2.97, 5647616))

# Wicarlink LYTPMS
check("wicarlink-1",
      parse_wicarlink(bytes.fromhex("0201060303B0FB12FFAC00D043520008DA001D10FF1100AF2206")),
      (210.6, 27, 3.3, 402095))

# Sysgration — حزمة مركّبة حسب الصيغة الموثقة: أمامي أيسر، 240 kPa، 25°C، بطارية 90%
sys_packet = bytes([0x80, 0xEA, 0xCA, 0x01, 0x02, 0x03]) \
    + struct.pack("<i", 240000) + struct.pack("<i", 2500) + bytes([90, 0])
check("sysgration-1", parse_sysgration(sys_packet), (240.0, 25.0, 90, "FL"))

print("\nكل المفككات سليمة على الحزم الحقيقية.")
