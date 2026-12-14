# https://developer.android.com/build/shrink-code

## Helps debug release versions
-dontobfuscate

## Rules for NewPipeExtractor
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
## Rules for Rhino and Rhino Engine
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**

## Rules for ExoPlayer
-keep class com.google.android.exoplayer2.** { *; }

## Rules for OkHttp. Copy pasted from https://github.com/square/okhttp
-dontwarn okhttp3.**
-dontwarn okio.**

## See https://github.com/TeamNewPipe/NewPipe/pull/1441
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

## For some reason NotificationModeConfigFragment wasn't kept (only referenced in a preference xml)
-keep class org.schabi.newpipe.settings.notifications.** { *; }

# Prevent R8 from stripping or renaming Protobuf internal fields
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

## Keep Kotlinx Serialization classes
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.schabi.newpipe.**$$serializer { *; }
-keepclassmembers class org.schabi.newpipe.** {
    *** Companion;
}
-keepclasseswithmembers class org.schabi.newpipe.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# See https://github.com/TeamNewPipe/NewPipe/issues/13508
-keep class org.ocpsoft.prettytime.i18n.Resources* { *; }


# Component discovery and model registration are reflective in ML Kit.
-keep class com.google.mlkit.common.internal.CommonComponentRegistrar { *; }
-keep class com.google.mlkit.nl.translate.NaturalLanguageTranslateRegistrar { *; }
# Exercise this exact implementation in the signed release instrumentation test.
-keep class org.schabi.newpipe.player.ui.GoldCaptionTranslator {
    <init>(...);
    void prepare();
    void render(...);
    void setLookahead(...);
    void updatePosition(long);
    boolean hasPreparedText(java.lang.String);
    void close();
}

# Test entry point constructs the same cue API that the release player uses.
-keep class com.google.android.exoplayer2.text.Cue { public java.lang.CharSequence text; }
-keep class com.google.android.exoplayer2.text.Cue$Builder {
    public <init>();
    public com.google.android.exoplayer2.text.Cue$Builder setText(java.lang.CharSequence);
    public com.google.android.exoplayer2.text.Cue build();
}

# Exercise the exact caption presentation the signed player uses.
-keep class org.schabi.newpipe.player.ui.GoldCaptionDisplay {
    static void apply(...);
    static com.google.android.exoplayer2.text.Cue translatedCue(java.lang.String);
    static com.google.android.exoplayer2.text.Cue providerCue(java.lang.String);
    static *** spokenSentence(java.lang.String);
}

-keep class org.schabi.newpipe.player.ui.GoldCaptionLookahead {
    static *** decode(byte[], java.lang.String);
    static java.lang.String youtubeGermanUrl(java.lang.String);
}

-keep class org.schabi.newpipe.player.GoldCaptionTimeline {
    java.util.List activeAt(long);
    public boolean hasText();
    public java.util.List dubBlocks(long);
    public boolean covers(org.schabi.newpipe.player.GoldCaptionTimeline, long);
}

-keepclassmembers class org.schabi.newpipe.player.GoldDubPlan$Block {
    public java.lang.String speaker;
    public java.lang.String text;
    public long fromMs;
}

# Test the actual retained rolling presentation state in the signed APK.
-keep class org.schabi.newpipe.player.GoldCaptionSequence {
    public <init>();
    public boolean acceptSource(java.lang.String, long);
    public java.lang.String roll(java.lang.String);
    public void resetPlayback();
}

# Verify that the exact on-device narration writer makes an Android-playable track.
-keep class org.schabi.newpipe.player.GoldDubWave {
    public <init>(java.io.File, long);
    public void add(java.io.File, long);
    public float addOrRetryRate(java.io.File, long, long);
    public *** addNatural(java.io.File, long);
    public void finish(long);
    public boolean add(java.io.File, long, long);
    public void close();
}

# Exercise the exact official-track precedence used by the signed release.
-keep class org.schabi.newpipe.player.GoldDubEligibility {
    public static boolean isGermanAudio(java.util.Locale, java.lang.String, java.lang.String);
    public static boolean offerFallback(boolean, boolean, boolean);
}


# Exercise the signed build's early playback window from the emulator test.
-keep class org.schabi.newpipe.player.GoldDubSegments {
    public static java.util.List plan(java.util.List, long, long);
    public static int next(java.util.List, boolean[], long);
}
-keepclassmembers class org.schabi.newpipe.player.GoldDubSegments$Window {
    public long start;
    public int first;
    public int afterLast;
}


# Offline ASR native entry points and release-only integration test.
-keep class org.schabi.newpipe.player.ui.GoldOfflineAsr { *; }
-keep class org.schabi.newpipe.player.ui.GoldOfflineAsr$Batch { *; }
-keep class org.schabi.newpipe.player.ui.GoldSelectedAudio { *; }

# Signed runtime fixture verifies the real comment header's scroll range.
-keep class org.schabi.newpipe.fragments.detail.GoldCommentHeader { *; }
-keepclassmembers class com.google.android.material.appbar.AppBarLayout {
    public int getTotalScrollRange();
}
