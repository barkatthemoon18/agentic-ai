package com.fuad.presentation.keyboard;

import javafx.scene.paint.Color;

/**
 * Soft visual values shared by the keyboard, aligned with the Command Deck (ui/core-visual.css):
 * faint outlines, light surfaces, glow only on interaction, and slow, sinusoidal timing.
 */
final class KeyboardVisualTokens {
    /** Decorative guides and engraved curves. */
    static final double GUIDE_ALPHA = 0.10;
    /** Resting outline of keys and decorative curves. */
    static final double OUTLINE_ALPHA = 0.22;
    /** Outline of passive panels such as the query field. */
    static final double PANEL_ALPHA = 0.28;
    /** Outline of selected or active controls. */
    static final double ACTIVE_ALPHA = 0.58;
    /** Outline while hovered or focused. */
    static final double HOVER_ALPHA = 0.68;

    static final double STROKE = 1.0;
    static final double STROKE_ACTIVE = 1.2;

    static final double HOVER_GLOW_RADIUS = 12;
    static final double HOVER_GLOW_ALPHA = 0.20;
    static final double ACTIVE_GLOW_RADIUS = 10;
    static final double ACTIVE_GLOW_ALPHA = 0.18;
    static final double HOVER_SECONDS = 0.22;

    /** Angular speeds in radians per second; the Command Deck core breathes at 2.2 rad/s. */
    static final double WAVE_RAD_PER_SECOND = 1.8;
    static final double AURA_RAD_PER_SECOND = 1.4;

    /** Nearly flat surface, like .core-panel (rgba(8, 28, 42, 0.72)). */
    static final Color PANEL_TOP = Color.rgb(10, 34, 50, 0.74);
    static final Color PANEL_BOTTOM = Color.rgb(8, 28, 42, 0.72);

    private KeyboardVisualTokens() {
    }
}
