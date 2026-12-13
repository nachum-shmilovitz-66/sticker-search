# Android, Compose and the Anthropic SDK ship their own rules.
# Keep line numbers so crash reports stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Compile-time annotation referenced by OpenTelemetry (pulled in by the Anthropic SDK); not needed at run time.
-dontwarn com.google.auto.value.AutoValue
