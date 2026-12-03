#!/usr/bin/env python3
"""Lịch phát sóng cho Bờm TV (phát triển bởi dRagon studio).

  channels <site.channels.xml> <out.xml>  : tạo danh sách kênh có xmltv_id = tên đã chuẩn hóa
  json <guide.xml> <out.json>             : chuyển guide.xml (XMLTV) sang JSON gọn cho app
"""
import json, re, sys, time, unicodedata
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from xml.sax.saxutils import escape

def norm(s):
    s = unicodedata.normalize('NFD', s or '')
    s = ''.join(ch for ch in s if unicodedata.category(ch) != 'Mn').replace('đ', 'd').replace('Đ', 'd').lower()
    s = re.sub(r'[^a-z0-9+]', '', s)
    s = re.sub(r'(fhd|hd|sd)$', '', s)
    return s

# Tên trong lịch K+ → các tên tương ứng trong danh sách kênh iptv-org
ALIASES = {
    'htvtt': ['htvthethao'],
    'thvl1': ['vinhlong1'], 'thvl2': ['vinhlong2'], 'thvl3': ['vinhlong3'], 'thvl4': ['vinhlong4'],
    'quocphong': ['qpvn', 'quocphongvietnam'],
    'hanoi1': ['h1', 'hanoitv1', 'hanoi'], 'hanoi2': ['h2', 'hanoitv2'],
    'danang1': ['dnrt1', 'danang'], 'thainguyen1': ['tn1', 'thainguyen'],
    'qtv1': ['quangninh1'], 'qtv3': ['quangninh3'],
    'hue': ['huetv', 'trt'], 'vungtau': ['brt', 'baria'],
    'htvcthuanviet': ['thuanviet'], 'onsports': ['onsportshd'], 'onsports+': ['onsportsplus'],
    'vtvcantho': ['vtv6cantho'], 'binhthuanbtv6': ['binhthuan2'],
}

def cmd_channels(src, out):
    root = ET.parse(src).getroot()
    seen, lines = set(), ['<?xml version="1.0" encoding="UTF-8"?>', '<channels>']
    for ch in root.findall('channel'):
        name = (ch.text or '').strip()
        key = norm(name)
        if not key or '.' in name or key in seen:
            continue
        seen.add(key)
        lines.append('  <channel site="%s" site_id="%s" lang="vi" xmltv_id="%s">%s</channel>' % (
            ch.get('site'), escape(ch.get('site_id') or ''), key, escape(name)))
    lines.append('</channels>')
    open(out, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
    print('::notice::Đã chuẩn bị %d kênh để lấy lịch' % len(seen))

def ts(s):
    # Ví dụ: 20261203120000 +0000
    return int(datetime.strptime(s.strip(), '%Y%m%d%H%M%S %z').timestamp())

def cmd_json(src, out):
    try:
        root = ET.parse(src).getroot()
    except Exception as e:
        print('::error::Không đọc được guide.xml: %s' % e); sys.exit(1)
    now = int(time.time())
    lo, hi = now - 3 * 3600, now + 40 * 3600
    names = {c.get('id'): (c.findtext('display-name') or c.get('id')) for c in root.findall('channel')}
    progs = {}
    for p in root.findall('programme'):
        try:
            s, e = ts(p.get('start')), ts(p.get('stop'))
        except Exception:
            continue
        if e < lo or s > hi:
            continue
        title = (p.findtext('title') or '').strip()
        if not title:
            continue
        progs.setdefault(p.get('channel'), []).append([s // 60, e // 60, title])
    ch = {}
    for cid, lst in progs.items():
        lst.sort()
        dedup = []
        for x in lst:
            if dedup and dedup[-1][0] == x[0]:
                continue
            dedup.append(x)
        key = norm(cid)
        ch[key] = dedup
        for a in ALIASES.get(key, []):
            ch.setdefault(a, dedup)
    count = sum(1 for k in progs)
    if count < 5:
        print('::error::Chỉ lấy được lịch của %d kênh — giữ nguyên bản cũ' % count)
        sys.exit(1)
    data = {'v': 1, 'generated': now, 'src': 'xem.kplus.vn via iptv-org/epg', 'ch': ch}
    json.dump(data, open(out, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
    print('::notice::Lịch phát sóng: %d kênh, %d chương trình' % (count, sum(len(v) for v in progs.values())))

if __name__ == '__main__':
    import os
    if len(sys.argv) != 4 or sys.argv[1] not in ('channels', 'json'):
        print(__doc__); sys.exit(2)
    if sys.argv[1] == 'json':
        os.makedirs(os.path.dirname(sys.argv[3]) or '.', exist_ok=True)
    {'channels': cmd_channels, 'json': cmd_json}[sys.argv[1]](sys.argv[2], sys.argv[3])
