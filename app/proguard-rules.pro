# Glance erzeugt Aktionen per Reflexion; die mitgelieferte Regel behält den Konstruktor nicht
-keep class * extends androidx.glance.appwidget.action.ActionCallback { <init>(); }
