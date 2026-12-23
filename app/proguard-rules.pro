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

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# VITURE One SDK (full flavor only): closed-source AAR that ships with NO consumer proguard rules
# of its own (checked app/libs/VITURE-SDK-1.0.7.aar — no proguard.txt inside). Exempt it entirely
# from shrinking/obfuscation rather than guess at what it needs internally; the `play` flavor
# doesn't include this dependency at all, so the rule is a harmless no-op there.
-keep class com.viture.sdk.** { *; }
-dontwarn com.viture.sdk.**

# SMB client (jcifs-ng): loads its providers and config classes by name.
-keep class jcifs.** { *; }
-dontwarn jcifs.**
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**
# jcifs asks its own BouncyCastle provider for exactly two algorithms: the MD4 digest (every
# password login) and the AESCMAC mac (signing on SMB 3.x). Everything else it takes from the
# platform or calls directly. The provider finds an algorithm by gluing names together: it loads
# "<package>.MD4$Mappings", which registers "<outer class name>$Digest", which is loaded by name in
# turn. R8 sees none of that and removed all of it, and a missing Mappings class is skipped without
# an error, so logins failed in release builds only. The outer classes are listed for their names.
-keep class org.bouncycastle.jcajce.provider.digest.MD4
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Mappings { public <init>(); }
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Digest { public <init>(); }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$Mappings { public <init>(); }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$AESCMAC { public <init>(); }

# The player's log names the errors of a film by their class, so keep those names readable.
-keepnames class * extends java.io.IOException

# Release builds drop informational logging: every Log.v/d/i call (and the string building feeding
# it) is removed by R8. Warnings and errors stay, they are the only trace of a field failure.
# The rule applies to libraries too; debug builds are not minified and keep all logs.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
