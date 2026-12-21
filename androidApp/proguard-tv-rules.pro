# Older Fire OS ART rejects the optimized Compose default-argument bridge for
# this large browser (FocusRequester register reused as an integer). Keep its
# argument/default-mask handling intact; the rest of the app still optimizes.
-keepclassmembers,allowobfuscation class com.torve.android.tv.screens.TvSeeAllScreenKt {
    public static void TvSeeAllScreen(...);
}

# Fire OS 7 verifies this method on entry to Media Servers, even before a
# detail page opens. Preserve its Compose mask arguments and prevent R8
# from merging it into the class used by the library landing screen.
-keep,allowobfuscation class com.torve.android.ui.watchlist.ServerLibraryDetailKt {
    public static void ServerLibraryDetail(...);
}
