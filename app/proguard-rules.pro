# WorkManager finds its generated database and workers by reflection.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep readable class names in crash reports.
-keepattributes SourceFile,LineNumberTable
