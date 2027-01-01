# Spritpreise

Android-App für aktuelle Spritpreise in Deutschland, ohne Konto, Werbung und Tracking.

> [!NOTE]
> **Ein privates Projekt, vollständig mit KI entwickelt**
>
> Ich bin kein Entwickler. Diese App ist für meinen eigenen Alltag entstanden, weil mir vergleichbare Apps nicht gefallen haben, und ihr Code wurde vollständig von einer KI (Claude) geschrieben. Ich teile sie gern, falls sie auch anderen nützt.
>
> Die Nutzung erfolgt auf eigene Verantwortung: Es gibt keine Garantie für Funktion, Richtigkeit oder Sicherheit und keinen Anspruch auf Support oder Updates. Preise und Öffnungszeiten können falsch oder veraltet sein. Sichere wichtige Daten bitte regelmäßig.

<img src="docs/karte.png" width="240" alt="Karte und Liste der Tankstellen">
<img src="docs/tankstelle.png" width="240" alt="Detailansicht einer Tankstelle">
<img src="docs/favoriten.png" width="240" alt="Favoriten mit farbigen Preisen">
<img src="docs/tankbuch.png" width="240" alt="Tankbuch mit Verbrauch und Kosten">
<img src="docs/statistik.png" width="240" alt="Statistik mit Kosten und Preisen im Verlauf">
<img src="docs/eintragen.png" width="240" alt="Tankfüllung eintragen mit grau berechneten Angaben">

Alle Preise und Einträge auf den Bildern sind erfunden.

## Funktionen

- **Preise im Umkreis:** Super E5, Super E10 und Diesel als Liste und auf der Karte, für gespeicherte Orte oder den eigenen Standort
- **Öffnungszeiten:** kommen für alle Tankstellen mit, auf Wunsch mit Hinweis kurz vor Ladenschluss
- **Durchschnittspreis** im Umkreis, Ersparnis in Euro und letzte Preisänderung je Tankstelle
- **Fahrzeuge:** auf Wunsch mehrere, jeweils mit Kraftstoff, Tankmenge und Verbrauch, der sich auch aus Kilometerstand und getankten Litern berechnen lässt
- **Tankbuch:** Tankfüllungen je Fahrzeug mit Verbrauch und Kosten, insgesamt und pro Monat mit Diagramm, in einem eigenen, abschaltbaren Tab. Zwei von Liter, Betrag und Literpreis genügen, Teiltankungen erkennt die App selbst.
- **Statistik:** Kosten, bezahlter Literpreis, Verbrauch, Kilometer und Liter als antippbare Diagramme in frei wählbaren Zeiträumen, mit Vergleich zum Vorjahr und Auswertung je Tankstelle
- **Notiz und Kassenbon:** auf Wunsch je Tankfüllung, das Foto bleibt in der App und ihren Sicherungen
- **Shortcuts:** langes Drücken auf das App-Symbol führt direkt zum Eintragen, zu Favoriten, Orten und mehr, frei wählbar. Dazu eine Kachel für die Schnelleinstellungen.
- **CSV:** Tankbuch exportieren und importieren, ohne doppelte Einträge
- **Aktualisierung:** automatisch oder auf Knopfdruck, Orte und Favoriten in der Nähe kommen mit derselben Anfrage mit
- **Sortierung:** nach Preis, Entfernung oder Preis inklusive Anfahrt ab dem eigenen Standort oder einer Adresse
- **Widgets:** für Favoriten und für einzelne Orte, mit eigenem Kraftstoff und auf Wunsch transparentem Hintergrund
- **Favoriten:** mit eigenen Namen, Notizen und Öffnungszeiten
- **Ausblenden:** Tankstellen, die nicht in Frage kommen, verschwinden aus Liste, Karte, Durchschnitt und Umkreis-Alarm
- **Webseiten:** Seite der Marke oder eine selbst eingetragene Adresse
- **Preisalarm:** Meldung, wenn ein Favorit oder die günstigste Tankstelle im Umkreis den Wunschpreis erreicht, mit Ruhezeit
- **Sicherung:** automatisch in einen gewählten Ordner oder von Hand als Datei, auf Wunsch mit Fotos und mit einem Passwort verschlüsselt, immer ohne API-Key
- **Sprachen:** Deutsch und Englisch

Alarme im Hintergrund brauchen einen eigenen API-Key und die Einstellung „Preise im Hintergrund abfragen“.

## API-Key

Die Preise liefert Tankerkönig. Einen kostenlosen Key gibt es unter [onboarding.tankerkoenig.de](https://onboarding.tankerkoenig.de). Er wird in der App eingetragen. Zum Ausprobieren gibt es einen Demo-Modus mit erfundenen Preisen.

Auf dem Gerät liegt der Key verschlüsselt, der Schlüssel dafür steckt im Android Keystore. Funktioniert der auf einem Gerät nicht, weist die App darauf hin, dass der Key unverschlüsselt gespeichert ist. In Sicherungen ist er nie enthalten.

## Verschlüsselte Sicherungen

Das Passwort steht nirgends in der Sicherung und lässt sich nicht zurücksetzen: Wer es verliert, kann die Dateien auf einem anderen Gerät nicht mehr öffnen. Das Format (`.spritbak`) ist offen, damit sich die Daten auch ohne die App lesen lassen:

| Teil | Inhalt |
|---|---|
| Kennung | `SPRITBAK` und ein Byte für die Version (1) |
| Kopf | Länge (4 Byte, Big Endian) und JSON: Einstellungen für Argon2id, Salt, verschlossener Schlüssel, Namen der benötigten Fotos |
| Inhalt | JSON oder, mit Fotos, ZIP, verschlüsselt mit AES-256-GCM in Abschnitten von 64 KiB (Tink, `AesGcmHkdfStreaming`), an Kennung und Kopf gebunden |

Aus dem Passwort entsteht mit Argon2id (32 MiB, 3 Durchgänge) ein Schlüssel, der den zufälligen Schlüssel der Sicherungen verschließt. Lesbar bleiben Datum der Sicherung, Größe und Zahl der Fotos. Einzelheiten stehen in [`Seal.kt`](app/src/main/java/de/local/spritpreise/core/Seal.kt).

## Technik

Kotlin, Jetpack Compose, Material 3 Expressive, MapLibre und Glance, für die Verschlüsselung [Tink](https://github.com/tink-crypto/tink-java) (Apache 2.0) und [Bouncy Castle](https://www.bouncycastle.org) (MIT). Läuft auf Handys und Tablets ab Android 13, auch ohne Google-Play-Dienste. Die Farben richten sich nach dem Hintergrundbild.

Es gibt eine gemeinsame APK für alle Geräte mit ARM-Prozessor (`arm64-v8a` und `armeabi-v7a`), also praktisch alle Handys. Für den Emulator (`x86_64`) wird mit `-Pemulator` gebaut.

## Installation

| Android | Version |
|---|---|
| 13 und neuer | [aktuelle Version](https://github.com/Ped1er/Spritpreise/releases/latest) |
| 8.0 bis 12 | [1.11](https://github.com/Ped1er/Spritpreise/releases/tag/v1.11), die letzte für ältere Geräte, ohne weitere Updates |

1. Passende APK aus der Tabelle herunterladen.
2. APK auf dem Handy antippen und die Installation aus dieser Quelle erlauben.

Updates einfach über die vorhandene App installieren, die Daten bleiben erhalten. Was sich geändert hat, steht in [CHANGELOG.md](CHANGELOG.md).

## Bauen

Voraussetzungen: JDK 21 und Android SDK 37.

```bash
./gradlew assembleDebug        # Debug-APK, liegt danach unter app/build/outputs/apk/
./gradlew testDebugUnitTest    # Unit-Tests
./gradlew assembleRelease      # Release-APK
./gradlew assembleDebug -Pemulator   # für den Emulator
```

Signiert wird das Release-APK nur, wenn `release.jks` und `keystore.properties` im Projektordner liegen. Beide sind geheim und deshalb nicht im Repo. Updates lassen sich nur mit demselben Schlüssel installieren.

## Datenquellen

- Preise: [Tankerkönig](https://creativecommons.tankerkoenig.de) / MTS-K, CC BY 4.0
- Karte: [OpenFreeMap](https://openfreemap.org), © OpenMapTiles
- Ortssuche: [Photon](https://photon.komoot.io)
- Kartendaten und Orte: © [OpenStreetMap-Mitwirkende](https://www.openstreetmap.org/copyright)

## Mitwirkende

- [@Ped1er](https://github.com/Ped1er): Idee, Vorgaben und Abnahme
- [Claude](https://github.com/claude) von Anthropic: Entwicklung mit [Claude Code](https://claude.com/claude-code)

## Lizenz

[PolyForm Noncommercial 1.0.0](LICENSE.md): Jeder darf den Code privat und für andere nicht kommerzielle Zwecke nutzen, ändern und weitergeben. Kommerzielle Nutzung ist nicht erlaubt. Verbindlich ist der Lizenztext.

Die Symbole stammen aus [Material Symbols](https://github.com/google/material-design-icons) (Apache 2.0). Für eingebundene Bibliotheken gelten deren eigene Lizenzen.
