# ProGuard / R8 规则
# release 已启用 R8（isMinifyEnabled / isShrinkResources）。
# 基础规则由 proguard-android-optimize.txt 提供；项目未使用反射/按名取资源，
# 暂无额外 keep 规则，后续如引入反射调用再在此补充。

# Jetpack Glance 传递引入 WorkManager：其 Room 生成的 WorkDatabase_Impl 由
# Room 通过反射按类名调用无参构造函数创建；R8 会裁掉这个看似无人调用的构造函数，
# 导致 release 包一启动就在 WorkManagerInitializer 里抛 NoSuchMethodException。
-keep class androidx.work.impl.WorkDatabase_Impl { <init>(); *; }
