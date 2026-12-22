package dev.continuitybridge.shizuku;

oneway interface IClipboardCallback {
    void onPrimaryClipChanged(String text);
}
