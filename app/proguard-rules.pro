# Keep Room entities, POJO query projections, and database classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep class com.voltlog.battery.data.local.SampleRangeStats { *; }
-dontwarn androidx.room.paging.**

# Keep enum names/values used by Room TypeConverters and DataStore Preferences
-keepclassmembers enum com.voltlog.battery.data.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep DataStore preferences
-keep class androidx.datastore.preferences.** { *; }

# Keep Jetpack Glance widgets and ActionCallback subclasses across app updates
# (GlanceAppWidgetManager persists GlanceAppWidget canonical class names in DataStore)
-keep class * extends androidx.glance.appwidget.GlanceAppWidget {
    public <init>();
}
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Keep WorkManager CoroutineWorker subclasses instantiated via reflection
-keep class com.voltlog.battery.monitor.BatteryMaintenanceWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
