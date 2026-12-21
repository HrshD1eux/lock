# Keep Device Admin, Widget, Tile, and Battery Alert components to prevent shrinking
-keep class com.HrshD1eux.Lock.LockDeviceAdminReceiver { *; }
-keep class com.HrshD1eux.Lock.LockWidgetProvider { *; }
-keep class com.HrshD1eux.Lock.LockTileService { *; }
-keep class com.HrshD1eux.Lock.LockAccessibilityService { *; }
-keep class com.HrshD1eux.Lock.BatteryMonitorService { *; }
-keep class com.HrshD1eux.Lock.BatteryChargingJobService { *; }
-keep class com.HrshD1eux.Lock.BatteryReceiver { *; }
-keep class com.HrshD1eux.Lock.BatteryThresholdActivity { *; }
