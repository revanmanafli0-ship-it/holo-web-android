#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import os, sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.abspath("app"))

import lang_data_1
import lang_data_2
import lang_data_3
import lang_data_4
import lang_data_5
import lang_data_6
import lang_data_7
import lang_data_8

BASE_FILE = "app/src/main/res/values/strings.xml"
base_tree = ET.parse(BASE_FILE)
base_items = [(e.attrib["name"], e.text or "") for e in base_tree.getroot().findall("string")]

def get_existing(path):
    if not os.path.exists(path):
        return {}
    try:
        t = ET.parse(path)
        return {e.attrib["name"]: e.text or "" for e in t.getroot().findall("string")}
    except Exception:
        return {}

def escape_val(s):
    if s is None:
        return ""
    out = s.replace('&', '&amp;') if '&amp;' not in s else s
    out = out.replace('<', '&lt;').replace('>', '&gt;')
    out = out.replace("\\'", "'").replace("'", "\\'")
    out = out.replace('\\"', '"').replace('"', '\\"')
    return out

def write_locale_file(lang_folder, extra_map):
    path = f"app/src/main/res/{lang_folder}/strings.xml"
    existing = get_existing(path)
    
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<!--',
        '  HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android',
        '  Copyright (C) 2026 Revan Manaflı',
        '  Licensed under GNU GPLv3.',
        '-->',
        '<resources>'
    ]
    
    for key, base_text in base_items:
        if key in existing:
            val = existing[key]
        elif key in extra_map:
            val = extra_map[key]
        else:
            val = base_text
        lines.append(f'    <string name="{key}">{escape_val(val)}</string>')
        
    lines.append('</resources>')
    lines.append('')
    
    content = '\n'.join(lines)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print(f"Successfully wrote {path} ({len(base_items)} strings).")

locales = [
    ("values-az", lang_data_1.AZ_EXTRA),
    ("values-ru", lang_data_1.RU_EXTRA),
    ("values-de", lang_data_2.DE_EXTRA),
    ("values-es", lang_data_2.ES_EXTRA),
    ("values-fr", lang_data_3.FR_EXTRA),
    ("values-it", lang_data_4.IT_EXTRA),
    ("values-pt", lang_data_5.PT_EXTRA),
    ("values-pl", lang_data_5.PL_EXTRA),
    ("values-uk", lang_data_6.UK_EXTRA),
    ("values-zh-rCN", lang_data_6.ZH_EXTRA),
    ("values-ja", lang_data_7.JA_EXTRA),
    ("values-ko", lang_data_7.KO_EXTRA),
    ("values-ar", lang_data_8.AR_EXTRA),
    ("values-fa", lang_data_8.FA_EXTRA),
]

for folder, emap in locales:
    write_locale_file(folder, emap)

print("All locales synchronized successfully!")
