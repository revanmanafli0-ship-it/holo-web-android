/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package org.holo.web.legal

object LicenseRegistry {

    data class ComponentNotice(
        val name: String,
        val version: String,
        val licenseId: String,
        val copyrightHolder: String,
        val sourceUrl: String,
        val summaryText: String
    )

    data class CorrespondingSourceInfo(
        val appName: String = "HoloWeb",
        val versionName: String = "1.0",
        val versionCodename: String = "Altair",
        val packageName: String = "org.holo.web",
        val copyright: String = "Copyright (C) 2026 Revan Manaflı",
        val license: String = "GNU General Public License v3.0 (GPL-3.0-or-later)",
        val relayLicense: String = "GNU Affero General Public License v3.0 (AGPL-3.0-or-later)",
        val sourceArchiveUrl: String = "Distributed with the HoloWeb project source archive (revanmanafli0@gmail.com)",
        val sourceSha256: String = "Release 1.0 \"Altair\" — GNU GPLv3 §6"
    )

    val correspondingSource = CorrespondingSourceInfo()

    val notices: List<ComponentNotice> = listOf(
        ComponentNotice(
            name = "HoloWeb Client",
            version = "1.0 \"Altair\"",
            licenseId = "GPL-3.0-or-later",
            copyrightHolder = "Copyright (C) 2026 Revan Manaflı",
            sourceUrl = "",
            summaryText = "This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version."
        ),

        ComponentNotice(
            name = "HoloRelay Transcoding Bridge",
            version = "1.0",
            licenseId = "AGPL-3.0-or-later",
            copyrightHolder = "Copyright (C) 2026 Revan Manaflı",
            sourceUrl = "",
            summaryText = "Optional self-hosted compression & SPA rendering server licensed under the GNU Affero General Public License v3.0."
        ),
        ComponentNotice(
            name = "wolfSSL (Native TLS 1.3 Stack Spec)",
            version = "5.7.6",
            licenseId = "GPL-2.0-or-later",
            copyrightHolder = "Copyright (C) 2006-2026 wolfSSL Inc.",
            sourceUrl = "https://github.com/wolfSSL/wolfssl",
            summaryText = "TLS 1.3 / 1.2, X25519, ChaCha20-Poly1305 cryptographic engine specification."
        ),
        ComponentNotice(
            name = "QuickJS (Sandbox Engine Spec)",
            version = "2024-02-14",
            licenseId = "MIT",
            copyrightHolder = "Copyright (c) 2017-2024 Fabrice Bellard & Charlie Gordon",
            sourceUrl = "https://bellard.org/quickjs/",
            summaryText = "Lightweight ES2020 JavaScript runtime architecture with memory & watchdog limits."
        ),
        ComponentNotice(
            name = "Lexbor / HTML5 Engine Spec",
            version = "2.3.0",
            licenseId = "Apache-2.0",
            copyrightHolder = "Copyright (C) 2018-2026 Alexander Borisov",
            sourceUrl = "https://github.com/lexbor/lexbor",
            summaryText = "Streaming HTML5 & CSS3 parser design."
        ),
        ComponentNotice(
            name = "Noto Sans & Noto Naskh Arabic",
            version = "2.013",
            licenseId = "OFL-1.1",
            copyrightHolder = "Copyright 2012-2024 Google LLC (Noto Project Authors)",
            sourceUrl = "https://github.com/notofonts",
            summaryText = "SIL Open Font License 1.1 embedded fallback typography for 16 languages including Azerbaijani (Ə/ə), Turkish, Cyrillic, and Arabic/Persian."
        ),
        ComponentNotice(
            name = "Mozilla CA Certificate Store",
            version = "2026-10",
            licenseId = "MPL-2.0",
            copyrightHolder = "Mozilla Foundation",
            sourceUrl = "https://curl.se/ca/cacert.pem",
            summaryText = "Trusted root certificate authority bundle."
        )
    )
}
