# Keep Room entities and database classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep DataStore preferences
-keep class androidx.datastore.preferences.** { *; }

# Keep Jetpack Glance ActionCallback subclasses instantiated via reflection
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
