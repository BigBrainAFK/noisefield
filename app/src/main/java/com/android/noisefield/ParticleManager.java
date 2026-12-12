package com.android.noisefield;

import android.view.MotionEvent;

public class ParticleManager
{
    // Layout of one particle inside particleData (also the GPU vertex layout, 9 floats = 36 bytes)
    static final int X = 0;
    static final int Y = 1;
    static final int Z = 2;
    static final int SPEED = 3;
    static final int WANDER = 4;
    static final int ALPHA_START = 5;
    static final int ALPHA = 6;
    static final int LIFE = 7;
    static final int DEATH = 8;

    // Length of one simulation step of the original. Its root() returned 35, which RenderScript
    // (JB, rsContext.cpp) turned into a vsync divider: (35 + 15) / 16 = every 3rd vsync,
    // so 3 * 16.67 ms = 50 ms per step (20 steps per second) on the 60 Hz phones of the time.
    private static final float REFERENCE_FRAME_MS = 50.0f;

    // Wander movement per step, same as the original noisefield.rs
    private static final float WANDER_SPEED = 0.33f;

    private final Noise noise = new Noise();

    //region Particle data
        private final int particleCount = 83;
        private final int particlePropertyCount = 9;
        private final int particleArrayLength = particleCount * particlePropertyCount;
        private final int particleArrayDataSize = particleArrayLength * 4;
        private final float[] particleData = new float[particleArrayLength];
    //endregion

    //region Touch data
        // Written on the UI thread (onTouch), read on the GL thread (updateParticles)
        private volatile boolean touchDown = false;
        private volatile float touchX = 0.0f;
        private volatile float touchY = 0.0f;
        private volatile boolean touchStarted = false;
        // Only touched on the GL thread
        private float touchInfluence = 0.0f;
    //endregion

    //region Dimensional data
        private volatile int width;
        private volatile int height;
        // Visible part of the particle field: {left, right, bottom, top}. Replaced as a whole so
        // the UI thread never sees a half updated set.
        private volatile float[] viewBounds;
    //endregion

    ParticleManager()
    {
        for (int i = 0; i < particleCount; i++)
        {
            respawn(i * particlePropertyCount);
        }
    }

    public int getParticleArrayDataSize()
    {
        return this.particleArrayDataSize;
    }

    public float[] getParticleData()
    {
        return particleData;
    }

    public int getParticleCount()
    {
        return particleCount;
    }

    public void setDimensions(int width, int height)
    {
        this.width = width;
        this.height = height;
    }

    public void setViewBounds(float left, float right, float bottom, float top)
    {
        viewBounds = new float[]{left, right, bottom, top};
    }

    private void respawn(int index)
    {
        final float[] p = particleData;
        p[index + X] = noise.boundRandom(-1.0f, 1.0f);
        p[index + Y] = noise.boundRandom(-1.0f, 1.0f);
        p[index + Z] = 0.0f;
        p[index + SPEED] = noise.boundRandom(0.0002f, 0.02f);
        p[index + WANDER] = noise.boundRandom(0.50f, 1.5f);
        p[index + DEATH] = 0;
        p[index + LIFE] = noise.boundRandom(300, 800);
        p[index + ALPHA_START] = noise.boundRandom(0.01f, 1.0f);
        p[index + ALPHA] = p[index + ALPHA_START];
    }

    /**
     * Advances the simulation.
     *
     * @param deltaMs time since the previous frame in milliseconds. The caller is expected to clamp
     *                this, so a long pause (screen off) does not fast-forward the simulation.
     */
    public void updateParticles(float deltaMs)
    {
        final float[] p = particleData;
        final float dt = deltaMs / REFERENCE_FRAME_MS; // 1.0 == one step of the original script

        if (touchStarted)
        {
            touchStarted = false;
            touchInfluence = 1.0f;
        }
        final boolean down = touchDown;
        final float tx = touchX;
        final float ty = touchY;

        if (down)
        {
            touchInfluence = 1.0f;
        }

        float rads, speed;

        for (int i = 0; i < particleCount; i++)
        {
            final int index = i * particlePropertyCount;

            if (p[index + LIFE] < 0.0f || p[index + X] < -1.2f ||
                    p[index + X] > 1.2f || p[index + Y] < -1.7f ||
                    p[index + Y] > 1.7f ||
                    Float.isNaN(p[index + X]) || Float.isNaN(p[index + Y]))
            {
                respawn(index);
            }

            float x = p[index + X];
            float y = p[index + Y];
            final float particleSpeed = p[index + SPEED];

            final float noiseValue = noise.getNoiseFloat2(x, y);

            if (touchInfluence > 0.0f)
            {
                final float dx = tx - x;
                final float dy = ty - y;
                final float touchDist = (float) Math.sqrt(dx * dx + dy * dy);

                rads = (float) Math.atan2(dx + noiseValue, dy + noiseValue);

                if (touchDist > 0.0f)
                {
                    speed = (0.25f + (noiseValue * particleSpeed + 0.01f)) / touchDist * 0.3f;
                    speed *= touchInfluence;
                }
                else
                {
                    speed = 0.3f;
                }

                speed *= dt;

                x += (float) Math.cos(rads) * speed * 0.2f;
                y += (float) Math.sin(rads) * speed * 0.2f;
            }

            speed = (noiseValue * particleSpeed + 0.01f) * dt;
            rads = (360 * noiseValue * p[index + WANDER]) * (float) Math.PI / 180.0f;

            x += (float) Math.cos(rads) * speed * WANDER_SPEED;
            y += (float) Math.sin(rads) * speed * WANDER_SPEED;

            p[index + X] = x;
            p[index + Y] = y;

            final float life = p[index + LIFE] - dt;
            final float death = p[index + DEATH] + dt;
            p[index + LIFE] = life;
            p[index + DEATH] = death;

            float alphaStart = p[index + ALPHA_START];
            final float dist = (float) Math.sqrt(x * x + y * y);

            if (dist >= 0.95f && alphaStart < 1.0f)
            {
                // Original: alphaStart += 0.01; alphaStart *= 1 - (dist - 0.95) once per frame.
                // Raise the factor to dt so the fade near the edge is the same at 30, 60 or 120 Hz.
                alphaStart += 0.01f * dt;
                alphaStart *= (float) Math.pow(Math.max(0.0f, 1.0f - (dist - 0.95f)), dt);
                p[index + ALPHA_START] = alphaStart;
            }

            if (death < 101.0f)
            {
                p[index + ALPHA] = alphaStart * death / 100.0f;
            }
            else if (life < 101.0f)
            {
                // Original: alpha *= life / 100 once per frame (exponential fade out).
                p[index + ALPHA] *= (float) Math.pow(Math.max(0.0f, life) / 100.0f, dt);
            }
            else
            {
                p[index + ALPHA] = alphaStart;
            }
        }

        if (touchInfluence > 0.0f)
        {
            touchInfluence = Math.max(0.0f, touchInfluence - 0.01f * dt);
        }
    }

    /** Called when the wallpaper is hidden: the finger-up event will never arrive then. */
    public void releaseTouch()
    {
        touchDown = false;
    }

    public void onTouch(MotionEvent event)
    {
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP ||
                action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_OUTSIDE)
        {
            touchDown = false;
        }
        else if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE ||
                action == MotionEvent.ACTION_POINTER_DOWN)
        {
            final int w = width;
            final int h = height;
            final float[] view = viewBounds;

            // Surface size not known yet: avoid dividing by zero (would turn particles into NaN)
            if (w <= 0 || h <= 0 || view == null || event.getPointerCount() <= 0)
            {
                return;
            }

            // Screen pixel -> particle field coordinates of what is visible there. The original
            // used fixed -1..1 ratios (and integer division) here, which put the attraction point
            // off from the finger once its view was off-center / taller than wide.
            touchX = view[0] + event.getX(0) / w * (view[1] - view[0]);
            touchY = view[3] - event.getY(0) / h * (view[3] - view[2]);
            touchDown = true;
            touchStarted = true;
        }
    }
}
