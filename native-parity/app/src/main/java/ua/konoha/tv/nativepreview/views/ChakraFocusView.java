package ua.konoha.tv.nativepreview.views;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import ua.konoha.tv.nativepreview.model.CatalogData;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Chakra Focus overlay drawing the active technique aura centered on .app-emblem.
 * Eliminates legacy rectangular orange bracket lines.
 * Runs on a continuous 60 FPS frame loop with smooth lerping and motion trails.
 */
public class ChakraFocusView extends View {
    private final TechniqueRenderer renderer;
    // Share decoded images, never another overlay's clock or coordinate state.
    private final TechniqueRenderer.FrogState frogState = new TechniqueRenderer.FrogState();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String currentTechnique = CatalogData.DEFAULT_TECHNIQUE_ID;
    private View targetView = null;
    private final RectF targetRect = new RectF();
    private final int[] targetLocation = new int[2];
    private final int[] overlayLocation = new int[2];

    private boolean isMotionEnabled = true;
    private boolean isActivityPaused = false;
    private boolean isDisposed = false;
    private boolean isListenerRegistered = false;
    private float burstLife = 0f;
    private long lastFrameTime = 0;
    private long animationStartTime = 0;

    // Smooth focus tracking coordinates
    private float currentCx = -1f;
    private float currentCy = -1f;
    private float currentR = 0f;
    private float targetCx = -1f;
    private float targetCy = -1f;
    private float targetR = 0f;
    private float currentAlpha = 0f;
    private View lastDrawnFrogTarget;
    private float lastFrogTargetX;
    private float lastFrogTargetY;

    private static class Trail {
        float ax, ay, bx, by;
        float life;
        String technique;
    }
    private final List<Trail> activeTrails = new ArrayList<>();

    private final TechniqueRenderer.OnBitmapLoadedListener loadListener = name -> {
        if (name == null) return;
        boolean matches = name.equals(currentTechnique)
                || ("gamabunta".equals(currentTechnique) && name.startsWith("gamabunta"));
        if (matches) {
            postInvalidate();
        }
    };

    private final Runnable animationRunnable = new Runnable() {
        @Override
        public void run() {
            if (!canRenderFrames() || !needsAnimation()) return;
            invalidate();
            postOnAnimation(this);
        }
    };

    public ChakraFocusView(Context context, TechniqueRenderer renderer) {
        super(context);
        this.renderer = renderer;
    }

    private synchronized void registerBitmapListener() {
        if (!isListenerRegistered && renderer != null) {
            renderer.addOnBitmapLoadedListener(loadListener);
            isListenerRegistered = true;
        }
    }

    private synchronized void unregisterBitmapListener() {
        if (isListenerRegistered && renderer != null) {
            renderer.removeOnBitmapLoadedListener(loadListener);
            isListenerRegistered = false;
        }
    }

    public void pause() {
        isActivityPaused = true;
        resetFrogTracking();
        removeCallbacks(animationRunnable);
    }

    public void resume() {
        isActivityPaused = false;
        startAnimationLoop();
    }

    public boolean isPaused() {
        return isActivityPaused;
    }

    private void startAnimationLoop() {
        removeCallbacks(animationRunnable);
        if (canRenderFrames() && needsAnimation()) postOnAnimation(animationRunnable);
    }

    private boolean canRenderFrames() {
        return !isDisposed && !isActivityPaused && isAttachedToWindow()
                && getWindowVisibility() == VISIBLE && isShown();
    }

    private boolean hasVisibleTarget() {
        return targetView != null && targetView.isAttachedToWindow() && targetView.isShown();
    }

    private boolean needsAnimation() {
        return isMotionEnabled && (hasVisibleTarget() || currentAlpha > 0.02f || !activeTrails.isEmpty());
    }

    public void setTechnique(String technique) {
        String nextTechnique = technique != null ? technique : CatalogData.DEFAULT_TECHNIQUE_ID;
        if (!nextTechnique.equals(currentTechnique)) resetFrogTracking();
        currentTechnique = nextTechnique;
        setElevation("gamabunta".equals(this.currentTechnique) ? 20f : 5f);
        startAnimationLoop();
        invalidate();
    }

    public void setMotionEnabled(boolean enabled) {
        this.isMotionEnabled = enabled;
        if (!enabled) {
            activeTrails.clear();
            burstLife = 0f;
            resetFrogTracking();
        }
        startAnimationLoop();
        invalidate();
    }

    public void triggerBurst() {
        this.burstLife = isMotionEnabled ? 1.0f : 0f;
        startAnimationLoop();
        invalidate();
    }

    public void setTargetView(View view) {
        if (this.targetView == view) return;
        this.targetView = view;
        this.burstLife = isMotionEnabled && view != null ? 1.0f : 0f;

        if (view != null) {
            View emblem = findEmblemView(view);
            // Initial focus can arrive before layout; the first draw will use the real bounds.
            if (emblem.getWidth() == 0 || emblem.getHeight() == 0) {
                startAnimationLoop();
                invalidate();
                return;
            }
            emblem.getLocationInWindow(targetLocation);
            getLocationInWindow(overlayLocation);
            float left = targetLocation[0] - overlayLocation[0];
            float top = targetLocation[1] - overlayLocation[1];
            float newTargetX = left + emblem.getWidth() / 2f;
            float newTargetY = top + emblem.getHeight() / 2f;
            float baseR = Math.min(emblem.getWidth(), emblem.getHeight()) * 0.45f;
            float newTargetR = baseR * getTechniqueScale(currentTechnique);

            if (currentCx > 0 && currentCy > 0 && isMotionEnabled) {
                float dist = (float) Math.hypot(newTargetX - currentCx, newTargetY - currentCy);
                if (dist > 10f) {
                    Trail t = new Trail();
                    t.ax = currentCx;
                    t.ay = currentCy;
                    t.bx = newTargetX;
                    t.by = newTargetY;
                    t.life = 0.45f;
                    t.technique = currentTechnique;
                    activeTrails.add(t);
                    if (activeTrails.size() > 6) activeTrails.remove(0);
                }
            } else {
                currentCx = newTargetX;
                currentCy = newTargetY;
                currentR = newTargetR;
            }

            targetCx = newTargetX;
            targetCy = newTargetY;
            targetR = newTargetR;

        }

        startAnimationLoop();
        invalidate();
    }

    private void resetFrogTracking() {
        lastDrawnFrogTarget = null;
        frogState.isJumping = false;
        frogState.landTime = 0L;
    }

    private void trackFrogTarget(long now) {
        // Use the last rendered card. Focus callbacks can run with provisional dock bounds.
        View previous = lastDrawnFrogTarget;
        if (previous != targetView) {
            float dx = Math.abs(targetCx - lastFrogTargetX);
            float dy = Math.abs(targetCy - lastFrogTargetY);
            boolean nearby = previous != null && previous.isAttachedToWindow()
                    && previous.getParent() == targetView.getParent()
                    && dx <= 1.5f * Math.max(previous.getWidth(), targetView.getWidth())
                    && dy <= 1.5f * Math.max(previous.getHeight(), targetView.getHeight());
            if (nearby && (dx > 10f || dy > 10f)) {
                renderer.hopGamabuntaTo(frogState, targetCx, targetCy, targetR, now);
            } else {
                resetFrogTracking();
            }
        }
        lastDrawnFrogTarget = targetView;
        lastFrogTargetX = targetCx;
        lastFrogTargetY = targetCy;
    }

    private View findEmblemView(View root) {
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                if (child instanceof ImageView) {
                    return child;
                }
            }
        }
        return root;
    }

    public View getTargetView() {
        return targetView;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        isDisposed = false;
        registerBitmapListener();
        startAnimationLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(animationRunnable);
        unregisterBitmapListener();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startAnimationLoop();
        else removeCallbacks(animationRunnable);
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) startAnimationLoop();
        else removeCallbacks(animationRunnable);
    }

    private float getTechniqueScale(String id) {
        if ("gamabunta".equals(id)) return 1.0f;
        switch (id != null ? id : "") {
            case "summoning":
            case "hiraishin":
                return 1.40f;
            case "sharingan":
                return 1.38f;
            case "rasengan":
            case "amaterasu":
                return 1.36f;
            case "kurama":
            case "fireball":
                return 1.34f;
            case "chidori":
            case "rasenshuriken":
                return 1.32f;
            default:
                return 1.34f;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        long uptime = android.os.SystemClock.uptimeMillis();
        if (animationStartTime == 0) {
            animationStartTime = uptime;
        }
        long now = isMotionEnabled ? uptime - animationStartTime : 0;
        float dt = lastFrameTime > 0 ? (uptime - lastFrameTime) / 1000f : 0.016f;
        if (dt > 0.05f) dt = 0.05f;
        lastFrameTime = uptime;

        if (burstLife > 0f) {
            burstLife -= dt * 2f;
            if (burstLife < 0f) burstLife = 0f;
        }

        // Draw motion trails between cards
        if (renderer != null && isMotionEnabled) {
            for (int i = activeTrails.size() - 1; i >= 0; i--) {
                Trail tr = activeTrails.get(i);
                tr.life -= dt;
                if (tr.life <= 0f) {
                    activeTrails.remove(i);
                } else {
                    renderer.drawTrail(canvas, tr.technique, tr.ax, tr.ay, tr.bx, tr.by, tr.life, now / 1000.0);
                }
            }
        }

        boolean visibleTarget = hasVisibleTarget();
        boolean frogActive = "gamabunta".equals(currentTechnique);
        boolean measuredTarget = false;
        if (visibleTarget) {
            View emblem = findEmblemView(targetView);
            if (emblem.getWidth() > 0 && emblem.getHeight() > 0) {
                emblem.getLocationInWindow(targetLocation);
                getLocationInWindow(overlayLocation);
                float left = targetLocation[0] - overlayLocation[0];
                float top = targetLocation[1] - overlayLocation[1];
                targetCx = left + emblem.getWidth() / 2f;
                targetCy = top + emblem.getHeight() / 2f;
                float baseR = Math.min(emblem.getWidth(), emblem.getHeight()) * 0.45f;
                targetR = baseR * getTechniqueScale(currentTechnique);
                measuredTarget = true;
            }
        }
        if (frogActive && isMotionEnabled && renderer != null) {
            if (measuredTarget) trackFrogTarget(now);
            else resetFrogTracking();
        }

        if (targetCx > 0 && targetCy > 0) {
            if (currentCx < 0 || frogActive || !isMotionEnabled) {
                currentCx = targetCx;
                currentCy = targetCy;
                currentR = targetR;
            } else {
                // Smooth glide tracking
                currentCx += (targetCx - currentCx) * 0.35f;
                currentCy += (targetCy - currentCy) * 0.35f;
                currentR += (targetR - currentR) * 0.35f;
            }

            float targetAlphaVal = visibleTarget ? 1.0f : 0.0f;
            if (isMotionEnabled) currentAlpha += (targetAlphaVal - currentAlpha) * 0.25f;
            else currentAlpha = targetAlphaVal;

            if (currentAlpha > 0.02f && renderer != null) {
                renderer.drawTechnique(canvas, currentTechnique, currentCx, currentCy, currentR,
                        now, burstLife, !isMotionEnabled, frogState);
            }
        }
    }
}
