#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import xml.etree.ElementTree as ET
import xml.sax.saxutils as saxutils
import os

BASE_FILE = "app/src/main/res/values/strings.xml"

# Read base strings in order
base_tree = ET.parse(BASE_FILE)
base_items = [(e.attrib["name"], e.text or "") for e in base_tree.getroot().findall("string")]
base_keys = [k for k, _ in base_items]
base_dict = dict(base_items)

print(f"Loaded {len(base_items)} base strings.")
