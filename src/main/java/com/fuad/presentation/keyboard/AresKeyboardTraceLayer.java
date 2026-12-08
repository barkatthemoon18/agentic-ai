package com.fuad.presentation.keyboard;

import javafx.animation.AnimationTimer;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Point2D;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.ArcTo;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.CubicCurveTo;
import javafx.scene.shape.Ellipse;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.Line;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.PathElement;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.transform.Rotate;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;
import java.util.function.Supplier;

import static com.fuad.presentation.keyboard.KeyboardVisualTokens.AURA_RAD_PER_SECOND;
import static com.fuad.presentation.keyboard.KeyboardVisualTokens.WAVE_RAD_PER_SECOND;

/**
 * Engraved curves with slow, independently timed light trails and soft touch feedback.
 *
 * <p>Motion follows the Command Deck core: gentle sinusoidal breathing, eased sweeps and exponential
 * smoothing. Every animated value derives from {@code elapsedSeconds} and fixed seeds so live rendering
 * and exported frames stay identical.
 */
final class AresKeyboardTraceLayer extends Group {
    private static final Color ETCH = Color.web("#7699a7");
    private static final Color LIGHT = Color.web("#78ecff");
    private static final Color ACTIVE = Color.web("#39d5ff");
    private static final double HUB_X = 158;
    private static final double HUB_Y = 216;
    private static final double COMMUNICATION_BASELINE = 374;

    /** Engraved curves are drawn at this fraction of their nominal opacity. */
    private static final double ENGRAVING_SCALE = 0.60;
    /** A reflection breathes once every {@code interval * REFLECTION_PERIOD_SCALE} seconds. */
    private static final double REFLECTION_PERIOD_SCALE = 1.25;
    private static final double REFLECTION_PEAK = 0.38;
    /** Sweeps run roughly 1.6 times less often and last 3.8 to 5.5 seconds. */
    private static final double TRAIL_INTERVAL_SCALE = 1.6;
    private static final double TRAIL_MIN_SECONDS = 3.8;
    private static final double TRAIL_MAX_SECONDS = 5.5;
    private static final double TRAIL_PEAK = 0.50;
    private static final double TRAIL_TRIGGER_SECONDS = 2.4;
    private static final double TRAIL_RETRIGGER_SECONDS = 1.2;
    private static final double TOUCH_SECONDS = 1.4;
    private static final double POINTER_HALO_OPACITY = 0.08;
    private static final double POINTER_SMOOTHING_SECONDS = 0.25;
    private static final double WAVE_LEFT = 327;
    private static final double WAVE_WIDTH = 340;
    private static final double WAVE_BASELINE = 160;
    private static final double WAVE_AMPLITUDE = 2.0;
    private static final int WAVE_POINTS = 72;

    private final List<Glimmer> glimmers = new ArrayList<>();
    private final List<LightTrail> trails = new ArrayList<>();
    private final List<TouchPulse> pulses = new ArrayList<>();
    private final List<Rotor> rotors = new ArrayList<>();
    private final Ellipse pointerHalo = new Ellipse(44, 30);
    private final Path inputWave = new Path();
    private final Path executeAura = AresKeyboardView.executeShape();
    private final Group communicationBars = new Group();
    private final List<Line> bars = new ArrayList<>();
    private final ChangeListener<Window> windowListener = (observable, previous, next) -> attachWindow(next);
    private final ChangeListener<Boolean> windowStateListener = (observable, previous, next) -> updateAnimation();
    private Scene attachedScene;
    private Window attachedWindow;
    private boolean animationsEnabled = true;
    private boolean running;
    private double elapsedSeconds;
    private long lastFrame;
    private Point2D pointer;
    private Point2D haloTarget;
    private double haloTargetOpacity;
    private int nextPulse;
    private final AnimationTimer timer = new AnimationTimer() {
        @Override
        public void handle(long now) {
            double delta = 0;
            if (lastFrame != 0) {
                delta = (now - lastFrame) / 1_000_000_000.0;
                elapsedSeconds += delta;
            }
            lastFrame = now;
            updateReflections();
            smoothPointerHalo(delta);
        }
    };

    AresKeyboardTraceLayer() {
        setManaged(false);
        setMouseTransparent(true);
        drawEngravings();
        drawReflections();
        drawLightTrails();
        drawInputWave();
        drawInteractionLights();
        drawExecuteAura();
        drawCommunicationBars();
        updateReflections();
        sceneProperty().addListener((observable, previous, next) -> attachScene(next));
        visibleProperty().addListener(windowStateListener);
    }

    void setAnimationsEnabled(boolean enabled) {
        animationsEnabled = enabled;
        updateAnimation();
    }

    boolean areAnimationsEnabled() {
        return animationsEnabled;
    }

    /**
     * The same deterministic event schedule drives live rendering and exported frames.
     */
    void jumpTo(Duration time) {
        if (time == null || !Double.isFinite(time.toMillis()) || time.lessThan(Duration.ZERO)) {
            throw new IllegalArgumentException("Animation time must be a finite, non-negative duration");
        }
        elapsedSeconds = time.toSeconds();
        lastFrame = 0;
        updateReflections();
    }

    Duration getAnimationTime() {
        return Duration.seconds(elapsedSeconds);
    }

    /** A sibling of this layer so the footer can place it above the surface. */
    Group communicationBars() {
        return communicationBars;
    }

    /** A sibling of this layer so the primary key can place it beneath its own surface. */
    Path executeAura() {
        return executeAura;
    }

    void respondToPointer(Point2D position) {
        pointer = position;
        haloTarget = position;
        haloTargetOpacity = POINTER_HALO_OPACITY;
        if (!running || pointerHalo.getOpacity() < 0.005) {
            pointerHalo.setCenterX(position.getX());
            pointerHalo.setCenterY(position.getY());
        }
        if (!running) {
            pointerHalo.setOpacity(haloTargetOpacity);
        }
    }

    void clearPointer() {
        pointer = null;
        haloTargetOpacity = 0;
        if (!running) {
            pointerHalo.setOpacity(0);
        }
    }

    void highlightAt(Point2D position) {
        LightTrail closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (LightTrail trail : trails) {
            double candidate = trail.distanceTo(position);
            if (candidate < distance) {
                distance = candidate;
                closest = trail;
            }
        }
        if (closest != null && elapsedSeconds - closest.triggeredAt > TRAIL_RETRIGGER_SECONDS) {
            closest.triggeredAt = elapsedSeconds;
        }
        updateReflections();
    }

    void pulseAt(Point2D position) {
        TouchPulse pulse = pulses.get(nextPulse);
        nextPulse = (nextPulse + 1) % pulses.size();
        pulse.light.setLayoutX(position.getX());
        pulse.light.setLayoutY(position.getY());
        pulse.startedAt = elapsedSeconds;
        highlightAt(position);
    }

    private void drawEngravings() {
        // Paired, broken arcs stay inside the gutters around the five action keys.
        etchedArc(129, 50, 310, 0.13);
        etchedArc(124, 214, 258, 0.47);
        etchedArc(127, 222, 253, 0.20);
        etchedArc(130, 237, 260, 0.13);
        etchedArc(124, 271, 319, 0.44);
        etchedArc(127, 275, 308, 0.19);
        etchedArc(124, 37, 79, 0.43);
        etchedArc(127, 46, 73, 0.18);
        etchedArc(124, 92, 132, 0.37);
        etchedArc(127, 100, 126, 0.17);
        etchedArc(124, 147, 205, 0.37);
        etchedArc(127, 157, 193, 0.17);

        // The two inner gutters drift a few degrees, like the slow rings of the Command Deck core.
        Group middle = rotor(4.0, 26.0, 0.0);
        middle.getChildren().addAll(
                etchPath(0.42, arc(64, 219, 265)), etchPath(0.18, arc(62, 230, 258)),
                etchPath(0.43, arc(64, 273, 319)), etchPath(0.35, arc(64, 37, 79)),
                etchPath(0.39, arc(64, 92, 133)), etchPath(0.17, arc(62, 100, 128)),
                etchPath(0.30, arc(64, 148, 207)));
        Group hub = rotor(-3.0, 20.0, 1.3);
        hub.getChildren().addAll(
                etchPath(0.28, arc(25, 218, 265)), etchPath(0.26, arc(25, 275, 322)),
                etchPath(0.24, arc(25, 38, 83)), etchPath(0.23, arc(25, 95, 135)));

        // Small notches occupy the ring gutter, away from the touch targets.
        for (double angle : new double[]{225, 227, 229, 279, 281, 283, 105, 107, 109}) {
            Point2D a = KeyboardGeometry.polar(HUB_X, HUB_Y, 129, angle);
            Point2D b = KeyboardGeometry.polar(HUB_X, HUB_Y, 132, angle);
            etch(0.28, new MoveTo(a.getX(), a.getY()), new LineTo(b.getX(), b.getY()));
        }
        etch(0.29, new MoveTo(284, 92), new CubicCurveTo(402, 63, 573, 67, 716, 88));
        etch(0.15, new MoveTo(344, 80), new CubicCurveTo(430, 64, 559, 67, 646, 79));
        etch(0.27, new MoveTo(300, 97), new CubicCurveTo(429, 68, 585, 72, 710, 94));
        etch(0.15, new MoveTo(529, 80), new CubicCurveTo(592, 82, 654, 89, 709, 99));
        etch(0.23, new MoveTo(734, 130), new CubicCurveTo(725, 193, 724, 275, 735, 329));
        etch(0.12, new MoveTo(731, 167), new CubicCurveTo(726, 215, 728, 275, 732, 303));

        // Bowed brackets give the primary action space around its illuminated rim.
        etch(0.47, new MoveTo(295, 170), new CubicCurveTo(286, 180, 286, 199, 295, 208));
        etch(0.23, new MoveTo(290, 173), new CubicCurveTo(281, 183, 282, 198, 290, 206));
        etch(0.47, new MoveTo(707, 170), new CubicCurveTo(716, 180, 716, 199, 707, 208));
        etch(0.23, new MoveTo(712, 173), new CubicCurveTo(721, 183, 720, 198, 712, 206));

        // Lower incisions echo the arched chassis beneath the contextual suggestions.
        etch(0.42, new MoveTo(290, 382), new CubicCurveTo(359, 367, 415, 365, 460, 370));
        etch(0.22, new MoveTo(316, 386), new CubicCurveTo(370, 375, 415, 372, 455, 375));
        etch(0.40, new MoveTo(584, 370), new CubicCurveTo(635, 366, 677, 372, 716, 382));
        etch(0.20, new MoveTo(590, 376), new CubicCurveTo(635, 373, 675, 378, 699, 386));
    }

    /**
     * A fixed, clipped holder keeps the radial compartment still while its content oscillates.
     */
    private Group rotor(double amplitude, double period, double phase) {
        Rotate rotate = new Rotate(0, HUB_X, HUB_Y);
        Group moving = new Group();
        moving.getTransforms().add(rotate);
        Group holder = new Group(moving);
        holder.setClip(AresKeyboardView.radialClip());
        getChildren().add(holder);
        rotors.add(new Rotor(rotate, amplitude, period, phase));
        return moving;
    }

    private void drawReflections() {
        // Each local reflection stays in place; only its light intensity changes.
        arcReflection(124, 226, 240, 0.4, 6.3, 17, 0.96);
        arcReflection(127, 279, 290, 2.1, 8.7, 31, 0.90);
        arcReflection(64, 240, 257, 3.8, 7.9, 47, 0.85);
        arcReflection(64, 101, 121, 1.4, 9.3, 71, 0.88);
        arcReflection(124, 167, 180, 4.8, 8.1, 89, 0.88);
        arcReflection(124, 49, 63, 6.3, 10.3, 97, 0.84);
        seamReflection(401, 371, 28, -0.065, 0.3, 6.7, 107, 0.94);
        seamReflection(607, 372, 24, 0.025, 3.2, 9.3, 131, 0.88);
        seamReflection(677, 377, 24, 0.16, 5.6, 11.7, 157, 0.86);
        seamReflection(529, 80, 24, 0.045, 1.1, 8.7, 181, 0.85);
        seamReflection(626, 86, 21, 0.12, 4.8, 10.1, 199, 0.82);
    }

    private void drawLightTrails() {
        // Long, soft sweeps follow the etched arcs instead of flashing the whole panel.
        orbitTrail(129, 215, 260, 0.2, 6.1, 211);
        orbitTrail(129, 267, 321, 2.4, 7.7, 223);
        orbitTrail(129, 144, 208, 1.2, 8.3, 227);
        orbitTrail(129, 88, 137, 3.2, 6.9, 229);
        orbitTrail(129, 36, 83, 4.5, 8.9, 233);
        orbitTrail(66, 218, 263, 1.7, 5.9, 239);
        orbitTrail(66, 94, 135, 3.8, 7.3, 241);
        curveTrail(294, 97, 407, 65, 579, 69, 711, 94, 0.0, 6.7, 251);
        curveTrail(706, 88, 576, 64, 430, 62, 344, 80, 2.8, 9.1, 257);
        curveTrail(271, 124, 287, 191, 287, 281, 274, 342, 0.7, 7.1, 263);
        curveTrail(731, 346, 712, 280, 712, 174, 731, 98, 2.0, 8.1, 269);
        curveTrail(289, 380, 347, 365, 405, 363, 460, 370, 0.9, 5.7, 271);
        curveTrail(715, 381, 671, 367, 628, 365, 584, 370, 2.2, 6.3, 277);
        curveTrail(754, 364, 823, 352, 936, 351, 1009, 364, 3.4, 8.7, 281);
        curveTrail(292, 177, 278, 189, 279, 209, 293, 222, 1.6, 5.3, 283);
        curveTrail(704, 222, 718, 208, 718, 189, 704, 177, 3.0, 6.1, 293);
    }

    private void orbitTrail(double radius, double start, double end, double first, double interval, long seed) {
        addTrail(() -> path(arc(radius, start, end)),
                t -> KeyboardGeometry.polar(HUB_X, HUB_Y, radius, start + (end - start) * t),
                first, interval, seed, true);
    }

    private void curveTrail(double x, double y, double ax, double ay, double bx, double by,
                            double endX, double endY, double first, double interval, long seed) {
        addTrail(() -> path(new MoveTo(x, y), new CubicCurveTo(ax, ay, bx, by, endX, endY)), t -> {
            double u = 1 - t;
            return new Point2D(u * u * u * x + 3 * u * u * t * ax + 3 * u * t * t * bx + t * t * t * endX,
                    u * u * u * y + 3 * u * u * t * ay + 3 * u * t * t * by + t * t * t * endY);
        }, first, interval, seed, false);
    }

    private void addTrail(Supplier<Path> geometry, DoubleFunction<Point2D> pointAt,
                          double first, double interval, long seed, boolean radial) {
        Path track = geometry.get();
        track.setStroke(LIGHT);
        track.setStrokeWidth(0.55);
        track.setOpacity(0.06);
        // A long, faint tail and a shorter, brighter body make the sweep fade out behind its head.
        Path halo = geometry.get();
        halo.setStroke(ACTIVE.deriveColor(0, 1, 1, 0.55));
        halo.setStrokeWidth(2.0);
        halo.setEffect(new GaussianBlur(6));
        halo.setOpacity(0.7);
        Path core = geometry.get();
        core.setStroke(LIGHT);
        core.setStrokeWidth(0.8);
        Group light = new Group(halo, core);
        light.setId("keyboard-trail-" + seed);
        light.setOpacity(0);
        if (radial) {
            track.setClip(AresKeyboardView.radialClip());
            light.setClip(AresKeyboardView.radialClip());
        }
        getChildren().addAll(track, light);
        trails.add(new LightTrail(light, halo, core, pointAt, first, interval * TRAIL_INTERVAL_SCALE, seed));
    }

    private void drawInputWave() {
        // Idle waveform of the query field, drawn like the core's: two summed sines under a sine envelope.
        inputWave.setId("keyboard-input-wave");
        inputWave.setFill(null);
        inputWave.setStroke(ACTIVE.deriveColor(0, 1, 1, 0.30));
        inputWave.setStrokeWidth(0.8);
        inputWave.setStrokeLineCap(StrokeLineCap.ROUND);
        inputWave.getElements().add(new MoveTo(WAVE_LEFT, WAVE_BASELINE));
        for (int i = 1; i <= WAVE_POINTS; i++) {
            inputWave.getElements().add(new LineTo(WAVE_LEFT + WAVE_WIDTH * i / WAVE_POINTS, WAVE_BASELINE));
        }
        getChildren().add(inputWave);
    }

    private void drawExecuteAura() {
        executeAura.setId("keyboard-execute-aura");
        executeAura.setFill(null);
        executeAura.setStroke(ACTIVE);
        executeAura.setStrokeWidth(3.0);
        executeAura.setEffect(new GaussianBlur(4));
        executeAura.setMouseTransparent(true);
    }

    private void drawInteractionLights() {
        pointerHalo.setId("keyboard-pointer-halo");
        pointerHalo.setFill(ACTIVE);
        pointerHalo.setEffect(new GaussianBlur(28));
        pointerHalo.setOpacity(0);
        getChildren().add(pointerHalo);
        // Reuse a bounded pool so repeated touches do not accumulate nodes or timers.
        for (int i = 0; i < 4; i++) {
            Arc outer = pulseArc(22, 126);
            Arc inner = pulseArc(202, 94);
            inner.setStrokeWidth(0.6);
            Group light = new Group(outer, inner);
            light.setId("keyboard-touch-pulse-" + i);
            light.setOpacity(0);
            getChildren().add(light);
            pulses.add(new TouchPulse(light, outer, inner));
        }
    }

    private static Arc pulseArc(double start, double length) {
        Arc arc = new Arc(0, 0, 10, 10, start, length);
        arc.setType(ArcType.OPEN);
        arc.setFill(null);
        arc.setStroke(LIGHT);
        arc.setStrokeWidth(0.9);
        arc.setStrokeLineCap(StrokeLineCap.ROUND);
        return arc;
    }

    private void drawCommunicationBars() {
        communicationBars.setId("keyboard-communication-bars");
        communicationBars.setManaged(false);
        communicationBars.setMouseTransparent(true);
        communicationBars.setAccessibleText("Espera de comunicación");
        for (int i = 0; i < 27; i++) {
            double x = AresKeyboardView.WIDTH / 2 + (i - 13) * 3.5;
            Line bar = new Line(x, COMMUNICATION_BASELINE, x, COMMUNICATION_BASELINE);
            bar.setId("communication-bar-" + i);
            bar.setStroke(LIGHT);
            bar.setStrokeWidth(i % 3 == 0 ? 1.15 : 0.8);
            bar.setStrokeLineCap(StrokeLineCap.ROUND);
            bars.add(bar);
            communicationBars.getChildren().add(bar);
        }
    }

    private void arcReflection(double radius, double start, double end, double first, double interval,
                               long seed, double peak) {
        Path halo = path(arc(radius, start, end));
        halo.setStroke(ACTIVE.deriveColor(0, 1, 1, 0.5));
        halo.setStrokeWidth(2.1);
        halo.setEffect(new GaussianBlur(6));
        Path core = path(arc(radius, start, end));
        core.setStroke(edgeLight());
        core.setStrokeWidth(0.9);
        Group light = new Group(halo, core);
        light.setClip(AresKeyboardView.radialClip());
        addGlimmer(light, first, interval, seed, peak);
    }

    private void seamReflection(double x, double y, double radius, double slope, double first, double interval,
                                long seed, double peak) {
        Ellipse haze = new Ellipse(x, y, radius, 2.2);
        haze.setFill(ACTIVE.deriveColor(0, 1, 1, 0.5));
        haze.setEffect(new GaussianBlur(10));
        haze.setRotate(Math.toDegrees(Math.atan(slope)));
        Path core = path(new MoveTo(x - radius * 0.73, y - radius * 0.73 * slope),
                new CubicCurveTo(x - radius * 0.25, y - 1.8 - radius * 0.25 * slope,
                        x + radius * 0.25, y - 1.8 + radius * 0.25 * slope,
                        x + radius * 0.73, y + radius * 0.73 * slope));
        core.setStroke(edgeLight());
        core.setStrokeWidth(0.55);
        addGlimmer(new Group(haze, core), first, interval, seed, peak);
    }

    private void addGlimmer(Group light, double first, double interval, long seed, double peak) {
        light.setOpacity(0);
        light.setId("keyboard-reflection-" + seed);
        getChildren().add(light);
        glimmers.add(new Glimmer(light, first, interval, seed, peak));
    }

    private void updateReflections() {
        for (Glimmer glimmer : glimmers) {
            double age = elapsedSeconds - glimmer.first();
            double intensity = 0;
            if (age >= 0) {
                // A symmetric cosine breath: no abrupt arrival, and each cycle peaks at its own strength.
                double period = glimmer.interval() * REFLECTION_PERIOD_SCALE;
                long cycle = (long) Math.floor(age / period);
                double breath = 0.5 - 0.5 * Math.cos(2 * Math.PI * (age % period) / period);
                intensity = Math.pow(breath, 1.5) * (0.55 + 0.45 * noise(glimmer.seed(), cycle));
            }
            glimmer.light().setOpacity(intensity * glimmer.peak() * REFLECTION_PEAK);
        }
        updateLightTrails();
        updateTouchPulses();
        updateCommunicationBars();
        updateRotors();
        updateInputWave();
        updateExecuteAura();
    }

    private void updateLightTrails() {
        for (LightTrail trail : trails) {
            double age = elapsedSeconds - trail.first;
            double progress = -1;
            if (age >= 0) {
                long event = (long) Math.floor(age / trail.interval);
                double slack = Math.max(0, trail.interval - TRAIL_MAX_SECONDS - 0.7);
                double onset = event == 0 ? 0 : noise(trail.seed, event) * slack;
                double duration = TRAIL_MIN_SECONDS
                        + noise(trail.seed + 19, event) * (TRAIL_MAX_SECONDS - TRAIL_MIN_SECONDS);
                progress = (age % trail.interval - onset) / duration;
            }
            double interactionAge = elapsedSeconds - trail.triggeredAt;
            if (interactionAge >= 0 && interactionAge < TRAIL_TRIGGER_SECONDS) {
                progress = interactionAge / TRAIL_TRIGGER_SECONDS;
            }
            if (progress < 0 || progress >= 1) {
                trail.light.setOpacity(0);
                continue;
            }
            double proximity = pointer == null ? 0 : Math.max(0, 1 - trail.distanceTo(pointer) / 160);
            trail.light.setOpacity(Math.pow(Math.sin(Math.PI * progress), 1.5) * TRAIL_PEAK
                    * (0.76 + 0.24 * proximity));
            // Cosine easing: the head accelerates and settles gently along the etched curve.
            double eased = 0.5 - 0.5 * Math.cos(Math.PI * progress);
            double head = eased * (trail.length + trail.haloDash);
            trail.halo.setStrokeDashOffset(trail.haloDash - head);
            trail.core.setStrokeDashOffset(trail.coreDash - head);
        }
    }

    private void updateTouchPulses() {
        for (TouchPulse pulse : pulses) {
            double progress = (elapsedSeconds - pulse.startedAt) / TOUCH_SECONDS;
            if (progress < 0 || progress >= 1) {
                pulse.light.setOpacity(0);
                continue;
            }
            double eased = 1 - Math.pow(1 - progress, 3);
            double radius = 11 + 35 * eased;
            pulse.outer.setRadiusX(radius);
            pulse.outer.setRadiusY(radius * 0.72);
            pulse.inner.setRadiusX(radius * 0.72);
            pulse.inner.setRadiusY(radius * 0.53);
            pulse.light.setRotate(progress * 12);
            pulse.light.setOpacity((1 - progress) * 0.38);
        }
    }

    private void updateCommunicationBars() {
        // A slow breath (about ten seconds a cycle) and offset ripples suggest standby, not live audio.
        double breath = 0.5 + 0.5 * Math.sin(elapsedSeconds * 0.6);
        for (int i = 0; i < bars.size(); i++) {
            double envelope = Math.exp(-Math.pow((i - 13) / 7.2, 2));
            double ripple = 0.5 + 0.5 * Math.sin(i * 0.71 - elapsedSeconds * 0.9)
                    * Math.cos(i * 0.23 + elapsedSeconds * 0.2);
            double height = 2 + envelope * (2 + 5 * breath + 3 * ripple);
            Line bar = bars.get(i);
            bar.setStartY(COMMUNICATION_BASELINE - height / 2);
            bar.setEndY(COMMUNICATION_BASELINE + height / 2);
            bar.setOpacity(0.10 + envelope * (0.19 + 0.10 * breath + 0.06 * ripple));
        }
    }

    private void updateRotors() {
        for (Rotor rotor : rotors) {
            rotor.rotate.setAngle(rotor.amplitude * Math.sin(2 * Math.PI * elapsedSeconds / rotor.period + rotor.phase));
        }
    }

    private void updateInputWave() {
        double time = elapsedSeconds * WAVE_RAD_PER_SECOND;
        for (int i = 0; i <= WAVE_POINTS; i++) {
            double envelope = Math.sin(Math.PI * i / WAVE_POINTS);
            double signal = Math.sin(time + i * 0.52) * 0.68 + Math.sin(time * 1.7 + i * 0.23);
            double y = WAVE_BASELINE + signal * envelope * WAVE_AMPLITUDE;
            PathElement element = inputWave.getElements().get(i);
            if (element instanceof MoveTo move) {
                move.setY(y);
            } else if (element instanceof LineTo line) {
                line.setY(y);
            }
        }
    }

    private void updateExecuteAura() {
        double pulse = 0.5 + 0.5 * Math.sin(elapsedSeconds * AURA_RAD_PER_SECOND);
        executeAura.setOpacity(0.10 + 0.14 * pulse);
    }

    /** Exponential smoothing, like the core's reactive signals, instead of jumping with the cursor. */
    private void smoothPointerHalo(double delta) {
        if (delta <= 0 || haloTarget == null) {
            return;
        }
        double alpha = 1 - Math.exp(-delta / POINTER_SMOOTHING_SECONDS);
        pointerHalo.setCenterX(pointerHalo.getCenterX() + (haloTarget.getX() - pointerHalo.getCenterX()) * alpha);
        pointerHalo.setCenterY(pointerHalo.getCenterY() + (haloTarget.getY() - pointerHalo.getCenterY()) * alpha);
        pointerHalo.setOpacity(pointerHalo.getOpacity() + (haloTargetOpacity - pointerHalo.getOpacity()) * alpha);
    }

    /**
     * Stable noise keeps seeks reproducible while varying each reflection's next onset and duration.
     */
    private static double noise(long seed, long event) {
        long value = seed + 0x9E3779B97F4A7C15L * (event + 1);
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return (value >>> 11) * 0x1.0p-53;
    }

    private void etchedArc(double radius, double start, double end, double opacity) {
        etch(opacity, arc(radius, start, end)).setClip(AresKeyboardView.radialClip());
    }

    private Path etch(double opacity, PathElement... elements) {
        Path path = etchPath(opacity, elements);
        getChildren().add(path);
        return path;
    }

    private static Path etchPath(double opacity, PathElement... elements) {
        Path path = path(elements);
        path.setStroke(ETCH);
        path.setStrokeWidth(0.45);
        path.setOpacity(opacity * ENGRAVING_SCALE);
        return path;
    }

    private static Path path(PathElement... elements) {
        Path path = new Path(elements);
        path.setFill(null);
        path.setStrokeLineCap(StrokeLineCap.ROUND);
        return path;
    }

    private static LinearGradient edgeLight() {
        return new LinearGradient(0, 0, 1, 0, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.TRANSPARENT), new Stop(0.34, LIGHT),
                new Stop(0.62, LIGHT), new Stop(1, Color.TRANSPARENT));
    }

    private static PathElement[] arc(double radius, double start, double end) {
        Point2D a = KeyboardGeometry.polar(HUB_X, HUB_Y, radius, start);
        Point2D b = KeyboardGeometry.polar(HUB_X, HUB_Y, radius, end);
        return new PathElement[]{new MoveTo(a.getX(), a.getY()),
                new ArcTo(radius, radius, 0, b.getX(), b.getY(), end - start > 180, true)};
    }

    private void attachScene(Scene scene) {
        if (attachedScene != null) {
            attachedScene.windowProperty().removeListener(windowListener);
        }
        attachedScene = scene;
        if (scene != null) {
            scene.windowProperty().addListener(windowListener);
        }
        attachWindow(scene == null ? null : scene.getWindow());
    }

    private void attachWindow(Window window) {
        if (attachedWindow != null) {
            attachedWindow.showingProperty().removeListener(windowStateListener);
            if (attachedWindow instanceof Stage previousStage) {
                previousStage.iconifiedProperty().removeListener(windowStateListener);
            }
        }
        attachedWindow = window;
        if (window != null) {
            window.showingProperty().addListener(windowStateListener);
            if (window instanceof Stage stage) {
                stage.iconifiedProperty().addListener(windowStateListener);
            }
        }
        updateAnimation();
    }

    private void updateAnimation() {
        boolean showing = attachedWindow != null && attachedWindow.isShowing();
        boolean minimized = attachedWindow instanceof Stage stage && stage.isIconified();
        boolean shouldRun = animationsEnabled && isVisible() && attachedScene != null && showing && !minimized;
        if (shouldRun != running) {
            running = shouldRun;
            lastFrame = 0;
            if (running) {
                timer.start();
            } else {
                timer.stop();
            }
        }
    }

    private record Glimmer(Group light, double first, double interval, long seed, double peak) {
    }

    private record Rotor(Rotate rotate, double amplitude, double period, double phase) {
    }

    private static final class LightTrail {
        private final Group light;
        private final Path halo;
        private final Path core;
        private final List<Point2D> samples = new ArrayList<>();
        private final double length;
        private final double haloDash;
        private final double coreDash;
        private final double first;
        private final double interval;
        private final long seed;
        private double triggeredAt = Double.NEGATIVE_INFINITY;

        private LightTrail(Group light, Path halo, Path core, DoubleFunction<Point2D> pointAt,
                           double first, double interval, long seed) {
            this.light = light;
            this.halo = halo;
            this.core = core;
            this.first = first;
            this.interval = interval;
            this.seed = seed;
            double total = 0;
            for (int i = 0; i < 49; i++) {
                Point2D point = pointAt.apply(i / 48.0);
                if (i > 0) {
                    total += point.distance(samples.get(i - 1));
                }
                samples.add(point);
            }
            length = total;
            haloDash = Math.clamp(length * 0.30, 20, 70);
            coreDash = Math.clamp(length * 0.14, 10, 30);
            halo.getStrokeDashArray().setAll(haloDash, length + haloDash * 2);
            core.getStrokeDashArray().setAll(coreDash, length + haloDash * 2);
        }

        private double distanceTo(Point2D position) {
            double nearest = Double.POSITIVE_INFINITY;
            for (Point2D sample : samples) {
                nearest = Math.min(nearest, position.distance(sample));
            }
            return nearest;
        }
    }

    private static final class TouchPulse {
        private final Group light;
        private final Arc outer;
        private final Arc inner;
        private double startedAt = Double.NEGATIVE_INFINITY;

        private TouchPulse(Group light, Arc outer, Arc inner) {
            this.light = light;
            this.outer = outer;
            this.inner = inner;
        }
    }
}
