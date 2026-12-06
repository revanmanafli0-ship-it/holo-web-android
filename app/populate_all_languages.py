#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Populates all values-*/strings.xml files with complete, high-quality translations
for all 273 strings in HoloWeb.
"""
import os
import xml.etree.ElementTree as ET

BASE_FILE = "app/src/main/res/values/strings.xml"

def escape_xml(s):
    if s is None:
        return ""
    # We escape &, <, > only if not already escaped or part of formatting
    # Replace single quotes with \' if not already escaped
    # For Android XML: double quotes must be escaped or string enclosed, & must be &amp;
    out = s
    out = out.replace("&", "&amp;") if "&amp;" not in out else out
    out = out.replace("<", "&lt;").replace(">", "&gt;")
    # Ensure quotes are escaped for Android resource parser
    # But preserve %1$s etc
    return out

def get_base():
    tree = ET.parse(BASE_FILE)
    return [(e.attrib["name"], e.text or "") for e in tree.getroot().findall("string")]

print("Starting language population...")
