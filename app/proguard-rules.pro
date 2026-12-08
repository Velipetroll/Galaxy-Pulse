# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Galaxy Pulse — R8 / ProGuard optimization rules

# Keep custom Android Views inflated from XML layouts
-keep public class me.ecogaming.heartratemonitor.ui.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Keep Navigation Fragments referenced in nav_graph.xml
-keep class me.ecogaming.heartratemonitor.fragments.** { *; }

# Keep Widget Provider, Foreground Scan Service, and Reminder Receiver
-keep class me.ecogaming.heartratemonitor.widget.** { *; }
-keep class me.ecogaming.heartratemonitor.reminder.** { *; }

# Preserve source/line info for readable crash reports
-keepattributes SourceFile,LineNumberTable