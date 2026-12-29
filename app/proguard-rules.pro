# Glance erzeugt Aktionen per Reflexion; die mitgelieferte Regel behält den Konstruktor nicht
-keep class * extends androidx.glance.appwidget.action.ActionCallback { <init>(); }
# Glance merkt sich den Klassennamen der Widgets, er muss über Updates gleich bleiben
-keepnames class * extends androidx.glance.appwidget.GlanceAppWidget
