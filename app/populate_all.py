#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Generator to update all values-*/strings.xml files in HoloWeb.
"""
import os
import xml.etree.ElementTree as ET

BASE_FILE = "app/src/main/res/values/strings.xml"
base_tree = ET.parse(BASE_FILE)
base_items = [(e.attrib["name"], e.text or "") for e in base_tree.getroot().findall("string")]
base_dict = dict(base_items)

# Common dictionaries for the missing keys
# We will define translations for each language.

def format_xml(lang_code, translations):
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<!--',
        '  HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android',
        '  Copyright (C) 2026 Revan Manaflı',
        '  Licensed under GNU GPLv3.',
        '-->',
        '<resources>'
    ]
    for key, base_val in base_items:
        val = translations.get(key, base_val)
        # Escape for XML
        # Escape & if not already escaped
        val_esc = val.replace("&", "&amp;") if "&amp;" not in val else val
        val_esc = val_esc.replace("<", "&lt;").replace(">", "&gt;")
        # If string contains single quotes, escape them with \'
        # But if already escaped, don't double escape
        val_esc = val_esc.replace("\\'", "'").replace("'", "\\'")
        # If string contains double quotes, escape them with \"
        val_esc = val_esc.replace('\\"', '"').replace('"', '\\"')
        lines.append(f'    <string name="{key}">{val_esc}</string>')
    lines.append('</resources>')
    lines.append('')
    return '\n'.join(lines)

print("Base XML template ready.")
