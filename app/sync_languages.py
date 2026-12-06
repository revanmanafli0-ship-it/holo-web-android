#!/usr/bin/env python3
import xml.etree.ElementTree as ET
import os

BASE_XML = "app/src/main/res/values/strings.xml"

def get_base_strings():
    tree = ET.parse(BASE_XML)
    root = tree.getroot()
    return [(e.attrib["name"], e.text or "") for e in root.findall("string")]

def get_existing(path):
    if not os.path.exists(path):
        return {}
    try:
        tree = ET.parse(path)
        return {e.attrib["name"]: e.text or "" for e in tree.getroot().findall("string")}
    except Exception as ex:
        print(f"Error reading {path}: {ex}")
        return {}

print("Checking base keys...")
base = get_base_strings()
print(f"Total base keys: {len(base)}")
