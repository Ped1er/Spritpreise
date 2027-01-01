# Änderungen

## 1.12 (01.01.2027)

**Neue Mindestversion**

- Die App braucht jetzt Android 13. Für Android 8 bis 12 bleibt 1.11 die letzte Version, sie bekommt keine Updates mehr.

**Behoben**

- Absturz beim Einrichten des Widgets „Ort“, wenn nicht alle Orte auf den Bildschirm passen
- Wurde die Erlaubnis für Benachrichtigungen abgelehnt, verschwand der Hinweis dazu nach wenigen Sekunden
- Ein ohne Internet gespeicherter API-Key wird nachträglich geprüft, ein aus 1.11 übernommener einmalig auch. Lehnt Tankerkönig ihn ab, steht das bei „Orte“, „Favoriten“ und den Tankstellen, bis er geändert ist
- Tankstellen ohne geladene Daten stehen nicht mehr rot als „Geschlossen“ da, und „Noch keine Preise“ erscheint bei den Favoriten nur, wenn wirklich alle fehlen
- Öffnungszeiten: „Pause einfügen“ verlängert die Zeiten nicht mehr, gleicher Beginn und gleiches Ende zeigen sofort „24 Stunden“, und Zurück schließt die Rückfrage zum Speichern
- Quer und im geteilten Bildschirm: Die Uhr ist nicht mehr abgeschnitten, Tankfüllungen lassen sich auch mit sehr großer Schrift eintragen, der Kassenbon bleibt nach dem Drehen sichtbar, und die Detailseite schließt sich nicht mehr
- Sehr große Schrift: Beträge im Tankbuch und Knöpfe in Hinweisen brechen nicht mehr mitten im Wort um
- Ruhezeit mit gleichem Beginn und Ende: Die App sagt jetzt, dass sie so nicht wirkt
- Sicherungen aus einer neueren Version der App werden als solche erkannt
- Ein geleerter Fahrzeugname wird wiederhergestellt, und schnelles Doppeltippen legt nur ein Fahrzeug an
- Fehlermeldungen bleiben nach einem Sprachwechsel nicht mehr in der alten Sprache stehen
- Scheitert das Aktualisieren, ist die Meldung auch nach dem Herunterrollen zu sehen, und die Rückfrage „Abfragelimit übergehen?“ bleibt beim Drehen offen
- Wurde die App kurz hintereinander zweimal geöffnet, etwa über ein Widget, lud „Preise aktualisieren“ nichts mehr
- „Teilen“ nennt bei Tankstellen ohne geladene Preise kein falsches Datum mehr
- Vorlesehilfen sagen bei Monaten ohne Ausgaben „kein Betrag“

## 1.11 (30.12.2026)

**Verschlüsselte Sicherungen**

- Automatische Sicherungen und solche von Hand lassen sich mit einem Passwort verschlüsseln, samt Fotos der Kassenbons. Beim Einrichten ist das vorausgewählt und abwählbar.
- Vorhandene automatische Sicherungen stellt die App um. Die unverschlüsselte Fassung löscht sie erst, wenn die verschlüsselte nachweislich lesbar ist.
- Passwort vorschlagen, prüfen und ändern unter „Daten und Info“. Ohne Passwort lassen sich verschlüsselte Sicherungen auf einem anderen Gerät nicht öffnen.
- Die CSV-Datei bleibt lesbar

**API-Key**

- Liegt auf dem Gerät jetzt verschlüsselt, der Schlüssel dafür im Android Keystore

**Bedienung und Texte**

- Der Tab „Fahrzeug“ heißt jetzt wie seine Seite: „Tankbuch“
- Bezeichnungen und Hinweise in beiden Sprachen verständlicher und einheitlicher, neu mit Anleitung für die Widgets
- Beim Bearbeiten der Öffnungszeiten sagt die App, wenn die Zeiten des Betreibers fehlen und nur eine Vorlage da steht
- „Preisalarme“ in den Einstellungen führt direkt zur Abfrage im Hintergrund
- Schlägt eine automatische Sicherung fehl, bietet die App das an, was wirklich hilft
- Vorlesehilfen erfahren, ob ein Preis für die Umgebung günstig oder teuer ist

**Behoben**

- Nach einem Tipp auf „Aktualisieren“ konnte jede Rückkehr zu „Orte“ oder „Favoriten“ neu laden und den Hinweis zum Abfragelimit zeigen, obwohl die Preise noch galten
- Drehen fragt auf der Detailseite nicht mehr neu ab und bricht weder Key-Prüfung noch Standortsuche ab
- Wurde bei offenem Filter ein anderer Ort über Widget oder Shortcut geöffnet, übernahm er den Umkreis des vorigen
- Ein selbst gewählter Kartenausschnitt bleibt beim Drehen und bei kleinen Bewegungen des Standorts erhalten
- Eine misslungene automatische Sicherung wird bald nachgeholt, nicht erst zum nächsten Termin
- Nach dem Einlesen in eine leere App gelten Häufigkeit und Anzahl der automatischen Sicherung aus dem eingelesenen Stand
- Die Kachel für die Schnelleinstellungen meldet, wenn sie schon vorhanden ist
- Bei großer Schrift ist nichts mehr abgeschnitten oder mitten im Wort getrennt (Preisalarm, Auswahlknöpfe, Öffnungszeiten)
- Kalender und lange Hinweise in Dialogen lassen sich quer und bei großer Schrift ganz lesen und bedienen
- Auf breiten Bildschirmen steht der Titel der Detailseite über dem Inhalt statt am linken Rand
- Automatische Sicherungen in der doppelten Stunde bei der Zeitumstellung im Herbst sind eindeutig benannt

## 1.10 (30.12.2026)

**Statistik**

- Eigene Seite im Tankbuch mit Verlauf von Kosten, bezahltem Literpreis, Verbrauch, Kilometern und Litern, für ein Fahrzeug oder alle
- 3, 6 oder 12 Monate, dieses Jahr, gesamt oder frei von–bis
- Diagramme antippen zeigt den genauen Wert und die Tankfüllungen dahinter
- Vergleich mit dem Zeitraum davor und dem Vorjahr, aber nur, wenn die Einträge dafür vollständig genug sind
- Auswertung je Tankstelle, ganz unten ein paar Rekorde

**Automatische Sicherung**

- In einen Ordner deiner Wahl: bei jeder Änderung, täglich, wöchentlich oder monatlich, mit frei wählbarer Anzahl
- Schnell aufeinander folgende Änderungen ergeben eine einzige Sicherung. Beim Aufräumen bleiben auch ältere Stände erhalten.
- Einlesen direkt aus dem Ordner, der jetzige Stand wird vorher gesichert

**Notiz und Kassenbon**

- Je Tankfüllung eine Notiz und ein Foto aus Kamera, Galerie oder Dateien, beides freiwillig. Die App liest daraus nichts aus und entfernt Standortdaten.
- Sicherung von Hand wahlweise mit Fotos, die CSV-Datei enthält die Notizen

**Außerdem**

- Kachel „Tankfüllung eintragen“ für die Schnelleinstellungen
- Übersicht in „Daten und Info“, was in welcher Sicherung steckt

## 1.9 (30.12.2026)

**Shortcuts am App-Symbol**

- Langes Drücken auf das App-Symbol führt direkt zu Tankfüllung eintragen, Favoriten, Mein Standort und Tankbuch
- In den Einstellungen wählbar und sortierbar, zusätzlich mit günstigster Tankstelle, Ortssuche, einzelnen Orten, Favoriten und Fahrzeugen

**Schneller eintragen**

- Von Liter, Betrag und Preis pro Liter genügen zwei Angaben, die dritte berechnet die App und zeigt sie grau an
- An der Tankstelle übernimmt die App Tankstelle und Preis selbst, wenn der genaue Standort freigegeben und eindeutig ist. Sonst schlägt sie einen Preis vor, der erst nach dem Antippen gilt.
- „Hier getankt“ in den Details einer Tankstelle
- Tankstelle je Eintrag, freiwillig und jederzeit änderbar
- Fehlende Angaben werden markiert, Geschätztes wird nie gespeichert

**Teiltankungen**

- Die App erkennt sie ohne Schalter und fasst sie für den Verbrauch mit den folgenden Füllungen zusammen. Kosten, Liter und Kilometer zählen sofort.
- Nachfrage im Tankbuch, wenn vermutlich eine Tankfüllung fehlt

**Tankbuch als CSV**

- Exportieren und wieder importieren, auch nach dem Bearbeiten in einer Tabelle
- Der Import zeigt vorher, was neu, vorhanden oder fehlerhaft ist, ergänzt nur und legt keine Einträge doppelt an

## 1.8 (30.12.2026)

- Orte: Die günstigste Tankstelle ist nicht mehr größer als die anderen
- Orte: Route-Symbol direkt an jeder Tankstelle wie bei den Favoriten. Die Details öffnet der Knopf, der beim Antippen einer Tankstelle erscheint, ebenso die Ersparnis.
- Orte: Die Knöpfe über der Liste sind kürzer benannt und passen ohne seitliches Scrollen in eine Zeile. Umkreis und Marken stecken zusammen in „Filter“. Bei sehr großer Schrift oder schmaler Liste neben der Karte bricht die Zeile um.
- Ganze Cent-Beträge ohne „,0“: „+1 ct“ statt „+1,0 ct“
- „Daten und Info“ verlinkt diese Projektseite

## 1.7 (29.12.2026)

**Läuft jetzt auf fast allen Handys**

- Ab Android 8.0 statt erst ab Android 15, in einer gemeinsamen APK für ältere und neue Handys
- Querformat, Tablets und Faltgeräte: Navigation links, Karte und Liste nebeneinander
- Sehr große Schrift: Preise und Beschriftungen bleiben lesbar
- Hinweis bei den Preisalarmen, wenn der Akkuschutz des Handys die App im Hintergrund bremst

**Überarbeitetes Design**

- Das beste Angebot steht hervorgehoben oben, mit Ersparnis und Route-Knopf
- Sortierung, „Geöffnet“, Umkreis, Preisalarm und Marken liegen als antippbare Chips über der Liste
- Favoriten: Preise in den Farben günstig, mittel und teuer, Abstand zum günstigsten und Route-Knopf
- Tankbuch: Kennzahlen als Kacheln und die Kosten der letzten Monate als Diagramm
- Die gewählte Tankstelle behält auf der Karte ihre Preisfarbe
- Ruhigere Einstellungen, bessere Kontraste im dunklen Design

**Behobene Fehler**

- Schlug das Laden der Favoriten fehl, fehlte die Meldung, und die Hintergrundabfrage versuchte es nicht erneut
- Hatten viele Tankstellen denselben Höchstpreis, erschienen sie grün
- Beim Drehen sprang die Liste an den Anfang, und Eingaben in einigen Dialogen gingen verloren
- Nach einem langen Wisch holte ein Tipp auf eine Tankstelle die Karte nicht hervor
- Eine Meldung oder ein Widget öffnete die Tankstelle hinter einem noch offenen Fenster
- Tankstellen ganz am Rand des Umkreises konnten fehlen
- Widgets übernehmen geänderte Öffnungszeiten und einzeln aktualisierte Preise sofort
- Hinweis, wenn sich Daten nicht speichern oder lesen lassen
- Vorübergehend geschlossene Tankstellen werden auch bei mehreren Ausnahmen erkannt
- Der Preisalarm sagt schon beim Anlegen, wenn Benachrichtigungen gesperrt sind
- Viele genauere Texte und bessere Ansagen für Vorlesehilfen

## 1.6 (29.12.2026)

- Tankbuch je Fahrzeug in einem eigenen Tab: Kilometerstand, Liter, Betrag und Datum eintragen, nachtragen, ändern und löschen. „Neu beginnen“ entfällt dafür, bisherige Einträge bleiben erhalten.
- Verbrauch der letzten Tankfüllung und insgesamt
- Kosten auf 100 km, Durchschnittspreis und gefahrene Strecke, dazu Verbrauch und Kosten pro Monat
- Vergessene Tankfüllungen lassen sich markieren, damit sie den Verbrauch nicht verfälschen
- Der Tab lässt sich in den Einstellungen abschalten und als Start-Tab wählen
- Preis inkl. Anfahrt rechnet ab einem Startpunkt: dem eigenen Standort oder einer Adresse. Bisher zählte die Mitte des gesuchten Orts. Ohne Startpunkt sortiert die App nach Preis und fragt beim Auswählen danach.

## 1.5 (29.12.2026)

- App jetzt auch auf Englisch: Sprache wählbar zwischen System, Deutsch und Englisch
- Einstellungen als kurze Übersicht mit Unterseiten
- „Mein Kraftstoff“: Damit startet die App. Umschalten über der Liste gilt nur vorübergehend.
- Fahrzeuge (auf Wunsch einschaltbar): mit eigenem Namen, Kraftstoff, Tankmenge und Verbrauch, Wechsel direkt über der Liste
- Verbrauch je Fahrzeug von Hand oder berechnet aus Kilometerstand und getankten Litern
- Start-Tab wählbar: Orte oder Favoriten
- Ersparnis in Euro gegenüber dem Durchschnitt im Umkreis
- Letzte Preisänderung je Kraftstoff, z. B. „vor 25 min um 2 ct gesenkt“
- Tankstellen lassen sich ausblenden und in den Einstellungen wieder einblenden
- Kraftstoff je Widget wählbar, beim Hinzufügen und später. Vorhandene Widgets folgen dem Standard der App.

## 1.4 (29.12.2026)

- Öffnungszeiten aller Tankstellen kommen jetzt direkt beim Laden eines Orts mit (neue Schnittstelle von Tankerkönig). Ausnahmen wie vorübergehende Schließungen lädt die Detailseite still nach.
- Neue Orte laden sofort, bis zu dreimal in drei Minuten. Derselbe Ort lädt frühestens nach einer Minute erneut. Der Hinweis zum Abfragelimit hat einen Knopf „Trotzdem laden“ mit Erklärung.
- Preisalarm für einen ganzen Umkreis: Die Glocke über der Liste meldet, wenn die günstigste geöffnete Tankstelle den Wunschpreis erreicht. Alarme für einzelne Tankstellen bleiben.
- Ruhezeit für Preisalarme
- Durchschnittspreis der geöffneten Tankstellen im Umkreis
- Hinweis „Schließt in … min“, Vorlauf einstellbar
- Tankstellen, die den gewählten Kraftstoff nicht führen, sind ausgeblendet und lassen sich in den Einstellungen einblenden
- Neues Widget für einen einzelnen Ort, Hintergrund aller Widgets wahlweise voll, getönt oder transparent
- Einstellung „Strenges Abfragelimit“: ausnahmslos höchstens eine Anfrage pro Minute, standardmäßig aus
- Helles Design: sanftere Schaltflächen statt dunkler Flächen
- Route: Bei Namen mit Klammern, z. B. „OIL! (Automatenstation)“, landete ein Teil des Namens in der Suche von Organic Maps

## 1.3 (29.12.2026)

- Automatisch aktualisiert wird nur noch der angezeigte Ort, beim Öffnen der App und beim Ortswechsel, wenn die Preise älter als 5 Minuten sind. Orte und Favoriten in der Nähe kommen mit derselben Anfrage mit, weiter entfernte lösen keine eigene mehr aus.

## 1.2 (29.12.2026)

- Höchstens eine Anfrage pro Minute an Tankerkönig, für alle Abfragen zusammen. Ist das Limit erreicht, erscheint ein Hinweis mit Countdown, danach wird automatisch geladen.
- Alle Orte und Favoriten werden gemeinsam aktualisiert, der gewählte Ort zuerst. Was in einen Umkreis von 25 km passt, kommt mit einer einzigen Anfrage, weiter Entferntes folgt im Minutenabstand.
- Neue Einstellung: automatisch oder nur auf Knopfdruck aktualisieren
- Öffnungszeiten werden 30 statt 7 Tage gespeichert
- Antippen in der Liste zeigt die Tankstelle auf der Karte, der neue Info-Knopf öffnet die Details
- Webseiten: Für viele Marken ist die Seite hinterlegt, eigene Adressen lassen sich je Tankstelle eintragen
- Fehler und Hinweise lassen sich schließen
- Preisverlauf entfernt: Es gibt keine freie Quelle, die ihn vollständig liefert. Bereits aufgezeichnete Verläufe werden beim Update gelöscht.

## 1.1 (28.12.2026)

- Tankstellen lassen sich umbenennen: Tankstelle öffnen, dann ⋮ und „Umbenennen“
- Ruhigere Übergänge zwischen den Seiten, die Karte scheint nicht mehr durch

## 1.0 (28.12.2026)

- Erste Version (nicht als Release auf GitHub)
