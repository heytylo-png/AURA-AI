package com.example.rig;

/**
 * Continuous movement for the Star portrait. Driven by the same fixed substeps as
 * the rig, independent of Compose recompositions, text streaming rate and audio FPS.
 * Only a coarse reading position enters the rig, never the user's draft.
 */
final class ConversationMotion {
    private double x, y, tilt, shoulders, eyes;
    private double xSpeed, ySpeed, tiltSpeed, shoulderSpeed;
    private double lastContact = 10.0;
    private StarAttention previous = StarAttention.IDLE;
    private boolean wasSpeaking;
    private double speechAge = 10.0;

    double turn() { return x; }
    double dip() { return y; }
    double roll() { return tilt; }
    double rise() { return shoulders; }
    double lookX() { return eyes; }
    double glance, brow, lids;

    private static double ease(double x) {
        double u = Math.max(0.0, Math.min(1.0, x));
        return u * u * (3.0 - 2.0 * u);
    }

    private static double beat(double time, double center, double width) {
        double d = (time - center) / width;
        return Math.exp(-d * d);
    }

    void step(StarAttention state, double t, double dt, int readingPosition, boolean speaking) {
        // The first token can arrive during the return to eye contact. Carry that
        // beat through the handoff. Never restart it for individual stream chunks.
        boolean generating = state == StarAttention.THINKING || state == StarAttention.REPLYING;
        if (generating && previous != StarAttention.THINKING && previous != StarAttention.REPLYING) {
            lastContact = 0.0;
        }
        if (speaking && !wasSpeaking) speechAge = 0.0;
        previous = state;
        wasSpeaking = speaking;
        speechAge += dt;
        lastContact += dt;
        double yaw = 0, dip = 0, roll = 0, up = 0, gaze = 0;
        glance = brow = lids = 0;

        if (state == StarAttention.TYPING) {
            // Lead with the eyes. Read a short phrase, look back up, and allow a
            // fresh glance during a long uninterrupted draft.
            double a = t % 3.94;
            double read = ease((a - 0.045) / 0.105) * (1 - ease((a - 1.02) / 0.36));
            double follow = ease((a - 0.14) / 0.31) * (1 - ease((a - 1.19) / 0.51));
            glance = 3.18 * read;
            gaze = read * (readingPosition < 0 ? 0 : -2.25 + 0.9 * Math.min(readingPosition, 5));
            lids = -1.67 * read;
            yaw = (gaze * 1.35 - 0.75) * follow;
            dip = 6.6 * follow;
            roll = -1.35 * follow;
            brow = 1.45 + 1.5 * beat(a, 1.5, 0.20);
        } else if (generating) {
            double a = lastContact;
            double meet = beat(a, 0.23, 0.16);
            double think = 0.0;
            if (state == StarAttention.THINKING) {
                // Avoid holding an upward stare for the entire network wait.
                double q = a % 5.75;
                think = ease((q - 0.35) / 0.19) * (1 - ease((q - 0.84) / 0.36));
                gaze = 2.35 * think;
                glance = -3.06 * think;
                yaw = 5.5 * think;
                roll = 2.65 * think;
            }
            double start = state == StarAttention.REPLYING ? beat(t, 0.245, 0.155) : 0;
            dip = -3.45 * meet - 2.65 * think + 3.7 * start;
            brow = (state == StarAttention.THINKING ? 3.96 : 0.8) + 2.3 * beat(a, 0.26, 0.113);
            lids = 1.13 * meet - 0.46 * start;
            up = 0.13 * meet + 0.12 * start;
        } else if (state == StarAttention.LISTENING) {
            double a = t % 4.76;
            double nod = beat(a, 0.79, 0.158) + 0.35 * beat(a, 1.17, 0.15);
            dip = 6.45 * nod - 1.6 * beat(a, 0.31, 0.18);
            brow = 2.4 + 1.14 * nod;
            lids = 0.64;
            roll = 1.4 * beat(a, 2.9, 0.76);
            yaw = -2.3 * beat(a, 2.79, 0.51);
        } else if (state == StarAttention.SPEAKING) {
            double accent = speaking ? beat(speechAge, 0.23, 0.139) : 0;
            dip = 4.35 * accent;
            up = 0.16 * accent;
            brow = 1.2 + 1.65 * accent;
            yaw = 2.9 * beat(t, 0.85, 0.46);
        } else if (state == StarAttention.AMUSED) {
            // A sideways tell just ahead of the smirk.
            gaze = -2.4 * beat(t, 0.33, 0.166);
            yaw = -4.0 * beat(t, 0.48, 0.30);
            roll = -2.5 * beat(t, 0.62, 0.38);
            dip = 4.8 * beat(t, 0.58, 0.14);
        } else if (state == StarAttention.SKEPTICAL || state == StarAttention.CURIOUS) {
            double dir = state == StarAttention.CURIOUS ? 1 : -1;
            yaw = 3.9 * dir * beat(t, 0.58, 0.43);
            dip = 3.35 * dir * beat(t, 0.45, 0.35);
        }
        // Damped springs preserve momentum through an interruption. The eyes
        // settle faster than the head. Shoulder movement trails the chin.
        eyes += (gaze - eyes) * (1 - Math.exp(-dt / 0.046));
        xSpeed += ((yaw - x) * 289 - 31 * xSpeed) * dt;
        ySpeed += ((dip - y) * 361 - 33 * ySpeed) * dt;
        tiltSpeed += ((roll - tilt) * 196 - 25 * tiltSpeed) * dt;
        shoulderSpeed += ((up - shoulders) * 225 - 27 * shoulderSpeed) * dt;
        x += xSpeed * dt;
        y += ySpeed * dt;
        tilt += tiltSpeed * dt;
        shoulders += shoulderSpeed * dt;
    }

    void copyFrom(ConversationMotion old) {
        x = old.x; y = old.y; tilt = old.tilt; shoulders = old.shoulders; eyes = old.eyes;
        xSpeed = old.xSpeed; ySpeed = old.ySpeed; tiltSpeed = old.tiltSpeed;
        shoulderSpeed = old.shoulderSpeed;
        previous = old.previous; lastContact = old.lastContact;
        speechAge = old.speechAge; wasSpeaking = old.wasSpeaking;
        glance = old.glance; brow = old.brow; lids = old.lids;
    }
}
