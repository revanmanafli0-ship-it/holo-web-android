#!/usr/bin/env python3
import xml.etree.ElementTree as ET
import xml.dom.minidom
import os

BASE_STRINGS = 'app/src/main/res/values/strings.xml'

def update_locale(loc_folder, translations):
    path = f'app/src/main/res/{loc_folder}/strings.xml'
    tree = ET.parse(path)
    root = tree.getroot()
    existing = set(s.attrib['name'] for s in root.findall('string'))
    
    added = 0
    for k, v in translations.items():
        if k not in existing:
            el = ET.SubElement(root, 'string', {'name': k})
            el.text = v
            added += 1
            existing.add(k)
            
    rough = ET.tostring(root, 'utf-8')
    reparsed = xml.dom.minidom.parseString(rough)
    lines = [l for l in reparsed.toprettyxml(indent='    ').splitlines() if l.strip()]
    header = '<?xml version="1.0" encoding="utf-8"?>\n<!--\n  HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android\n  Copyright (C) 2026 Revan Manaflı\n  Licensed under GNU GPLv3.\n-->\n'
    body = '\n'.join(lines[1:])
    with open(path, 'w', encoding='utf-8') as f:
        f.write(header + body + '\n')
    print(f'{loc_folder}: added {added}, total {len(existing)}')

if __name__ == '__main__':
    print('Translator utility ready.')
