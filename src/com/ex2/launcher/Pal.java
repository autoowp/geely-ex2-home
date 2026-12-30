package com.ex2.launcher;

/** Flyme Auto system-UI colour tokens (values-night / values), from mockup/home-v7.html. The only place colours live. */
final class Pal {
    static final int BRAND = 0xFF1368FB, ON_BRAND = 0xFFFFFFFF, GREEN = 0xFF2DB259, RED = 0xFFD93B42;
    /** Media art placeholders: same in both themes (v7 .art). */
    static final int[] ART_RADIO = {0xFF4A3A10, 0xFF2A1F06}, ART_BT = {0xFF1E3A5F, 0xFF0F1E33},
            ART_OTHER = {0xFFF06292, 0xFF8E24AA, 0xFF311B92};
    static final int ART_ICON = 0xD9FFFFFF;

    static final Pal DARK = new Pal(true, 0xFF20272E, 0xFF252A30, 0xF215191F, 0xFF404347,
            0xE5FFFFFF, 0x99FFFFFF, 0x66FFFFFF, 0x14FFFFFF, 0xFF2DB259, 0x33FFFFFF);
    // green text: #2db259 is only 2.2:1 on the light card
    static final Pal LIGHT = new Pal(false, 0xFFD3DBE5, 0xFFE2E5EA, 0xD9FFFFFF, 0xFFB8BECC,
            0xE5000000, 0x99000000, 0x66000000, 0x1A000000, 0xFF157034, 0x22000000);

    final boolean dark;
    final int page, card, group, fill, text, text2, text3, divider, greenText, ripple;

    private Pal(boolean dark, int page, int card, int group, int fill, int text, int text2, int text3,
                int divider, int greenText, int ripple) {
        this.dark = dark;
        this.page = page;
        this.card = card;
        this.group = group;
        this.fill = fill;
        this.text = text;
        this.text2 = text2;
        this.text3 = text3;
        this.divider = divider;
        this.greenText = greenText;
        this.ripple = ripple;
    }
}
