package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.VisibleForTesting
import com.example.model.DeviceAction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class GestureControlAccessibilityService : AccessibilityService() {

  companion object {
    private const val TAG = "GestoCamA11yService"
    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _lastDispatchError = MutableStateFlow<String?>(null)
    val lastDispatchError: StateFlow<String?> = _lastDispatchError.asStateFlow()

    @Volatile
    var instance: GestureControlAccessibilityService? = null
      private set

    fun clearDispatchError() {
      _lastDispatchError.value = null
    }

    fun isServiceEnabledInSettings(context: Context): Boolean {
      val expectedComponent =
        ComponentName(context, GestureControlAccessibilityService::class.java).flattenToString()
      val enabledServices =
        Settings.Secure.getString(
          context.contentResolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
      val splitter = TextUtils.SimpleStringSplitter(':')
      splitter.setString(enabledServices)
      while (splitter.hasNext()) {
        val service = splitter.next()
        if (service.equals(expectedComponent, ignoreCase = true)) {
          return true
        }
      }
      return false
    }
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  @Volatile private var windowManager: WindowManager? = null
  @Volatile private var displayManager: DisplayManager? = null
  @Volatile private var cachedScreenBoundsPx: Rect? = null
  @Volatile private var cachedSafeInteractiveBoundsPx: Rect? = null
  private var wandOverlayView: WandCursorOverlayView? = null
  private var wandOverlayAttached = false

  private var activeDragStroke: GestureDescription.StrokeDescription? = null
  private var dragGeneration = 0L
  private var dragInFlight = false
  private var dragStartPx = 0f
  private var dragStartPy = 0f
  private var dragLastPx = 0f
  private var dragLastPy = 0f
  private var dragLastMoveMs = 0L
  private var dragVxPxPerSec = 0f
  private var dragVyPxPerSec = 0f
  private var dragPeakVxPxPerSec = 0f
  private var dragPeakVxAtMs = 0L
  private var dragLastStrokeSentMs = 0L
  private var hasPendingDragTarget = false
  private var pendingDragPx = 0f
  private var pendingDragPy = 0f
  private var pendingDragEnd = false
  private data class PendingCursorUpdate(
    val visible: Boolean,
    val normX: Float,
    val normY: Float,
    val isClickLocked: Boolean,
    val actionProgress: Float,
    val isDragging: Boolean,
    val sourceTimestampMs: Long,
  )
  @Volatile private var pendingCursorUpdate: PendingCursorUpdate? = null
  private val cursorSyncScheduled = AtomicBoolean(false)
  private val cursorSyncRunnable = Runnable {
    cursorSyncScheduled.set(false)
    val next = pendingCursorUpdate ?: return@Runnable
    applyWandCursorOnMain(
      visible = next.visible,
      normX = next.normX,
      normY = next.normY,
      isClickLocked = next.isClickLocked,
      actionProgress = next.actionProgress,
      isDragging = next.isDragging,
      sourceTimestampMs = next.sourceTimestampMs,
    )
  }
  private val dragKeepaliveRunnable = Runnable {
    if (activeDragStroke != null && !dragInFlight) {
      flushPendingDragSegmentOnMain(forceKeepalive = true)
    }
  }

  private val displayListener =
    object : DisplayManager.DisplayListener {
      override fun onDisplayAdded(displayId: Int) = Unit

      override fun onDisplayRemoved(displayId: Int) = Unit

      override fun onDisplayChanged(displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) {
          cachedScreenBoundsPx = null
          cachedSafeInteractiveBoundsPx = null
          wandOverlayView?.postInvalidateOnAnimation()
        }
      }
    }
  private var isDisplayListenerRegistered = false

  override fun onServiceConnected() {
    super.onServiceConnected()
    windowManager = getSystemService(WindowManager::class.java)
    displayManager = getSystemService(DisplayManager::class.java)
    if (!isDisplayListenerRegistered) {
      displayManager?.registerDisplayListener(displayListener, mainHandler)
      isDisplayListenerRegistered = true
    }
    cachedSafeInteractiveBoundsPx = null
    cachedScreenBoundsPx = getScreenBoundsPx()
    _lastDispatchError.value = null
    instance = this
    _isConnected.value = true
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    cachedScreenBoundsPx = null
    cachedSafeInteractiveBoundsPx = null
    cachedScreenBoundsPx = getScreenBoundsPx()
    wandOverlayView?.postInvalidateOnAnimation()
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

  override fun onInterrupt() = Unit

  override fun onUnbind(intent: Intent?): Boolean {
    cleanupOnTeardown()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    cleanupOnTeardown()
    super.onDestroy()
  }

  private fun cleanupOnTeardown() {
    instance = null
    _isConnected.value = false
    if (isDisplayListenerRegistered) {
      runCatching { displayManager?.unregisterDisplayListener(displayListener) }
      isDisplayListenerRegistered = false
    }
    cachedScreenBoundsPx = null
    cachedSafeInteractiveBoundsPx = null
    pendingCursorUpdate = null
    cursorSyncScheduled.set(false)
    clearActiveDragStateOnMain()
    removeWandOverlayOnMain()
    mainHandler.removeCallbacksAndMessages(null)
  }

  fun updateWandCursor(
    visible: Boolean,
    normX: Float,
    normY: Float,
    isClickLocked: Boolean,
    actionProgress: Float,
    isDragging: Boolean = false,
    sourceTimestampMs: Long = 0L,
  ) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      pendingCursorUpdate = null
      applyWandCursorOnMain(
        visible = visible,
        normX = normX,
        normY = normY,
        isClickLocked = isClickLocked,
        actionProgress = actionProgress,
        isDragging = isDragging,
        sourceTimestampMs = sourceTimestampMs,
      )
      return
    }
    pendingCursorUpdate =
      PendingCursorUpdate(
        visible = visible,
        normX = normX,
        normY = normY,
        isClickLocked = isClickLocked,
        actionProgress = actionProgress,
        isDragging = isDragging,
        sourceTimestampMs = sourceTimestampMs,
      )
    if (cursorSyncScheduled.compareAndSet(false, true)) {
      if (!mainHandler.post(cursorSyncRunnable)) {
        cursorSyncScheduled.set(false)
      }
    }
  }

  private fun applyWandCursorOnMain(
    visible: Boolean,
    normX: Float,
    normY: Float,
    isClickLocked: Boolean,
    actionProgress: Float,
    isDragging: Boolean,
    sourceTimestampMs: Long,
  ) {
    if (!visible) {
      if (wandOverlayAttached) {
        wandOverlayView?.setCursorState(
          visible = false,
          normX = normX,
          normY = normY,
          isClickLocked = false,
          actionProgress = 0f,
          isDragging = false,
          sourceTimestampMs = sourceTimestampMs,
        )
        wandOverlayView?.visibility = View.GONE
      }
    } else {
      val view = ensureWandOverlayAttachedOnMain()
      if (view != null) {
        if (view.visibility != View.VISIBLE) {
          view.visibility = View.VISIBLE
        }
        view.setCursorState(
          visible = true,
          normX = normX.coerceIn(0f, 1f),
          normY = normY.coerceIn(0f, 1f),
          isClickLocked = isClickLocked,
          actionProgress = actionProgress.coerceIn(0f, 1f),
          isDragging = isDragging,
          sourceTimestampMs = sourceTimestampMs,
        )
      }
    }
  }

  private fun ensureWandOverlayAttachedOnMain(): WandCursorOverlayView? {
    val wm =
      windowManager ?: (getSystemService(WindowManager::class.java).also { windowManager = it })
        ?: return null
    wandOverlayView?.let { existing ->
      if (wandOverlayAttached) return existing
    }
    val view = wandOverlayView ?: WandCursorOverlayView(this).also { wandOverlayView = it }
    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
      }
    val added =
      runCatching {
          wm.addView(view, params)
          wandOverlayAttached = true
          true
        }
        .getOrElse { err ->
          Log.w(TAG, "Unable to attach TYPE_ACCESSIBILITY_OVERLAY wand cursor", err)
          wandOverlayAttached = false
          false
        }
    return if (added) view else null
  }

  private fun removeWandOverlayOnMain() {
    val view = wandOverlayView
    if (view != null && wandOverlayAttached) {
      runCatching { windowManager?.removeViewImmediate(view) }
        .onFailure { runCatching { windowManager?.removeView(view) } }
    }
    wandOverlayAttached = false
    wandOverlayView = null
  }

  fun dispatchWandTap(normX: Float, normY: Float): Boolean {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      return dispatchWandTapOnMain(normX, normY)
    }
    return mainHandler.post {
      runCatching { dispatchWandTapOnMain(normX, normY) }
        .onFailure { Log.w(TAG, "Failed dispatching wand tap", it) }
    }
  }

  private fun dispatchWandTapOnMain(normX: Float, normY: Float): Boolean {
    _lastDispatchError.value = null
    val bounds = getScreenBoundsPx()
    val safeBounds = getSafeInteractiveBoundsPx(bounds)
    val width = bounds.width().toFloat().coerceAtLeast(320f)
    val height = bounds.height().toFloat().coerceAtLeast(480f)
    val (px, py) = resolveClampedScreenPoint(normX, normY, bounds, safeBounds)
    val clampedX = ((px - bounds.left) / width).coerceIn(0f, 1f)
    val clampedY = ((py - bounds.top) / height).coerceIn(0f, 1f)

    wandOverlayView?.triggerClickRipple(clampedX, clampedY)

    val path = Path().apply { moveTo(px, py) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return runCatching { dispatchGesture(gesture, buildGestureCallback(), mainHandler) }
      .getOrDefault(false)
  }

  fun dispatchWandDrag(
    phase: com.example.vision.WandDragPhase,
    normX: Float,
    normY: Float,
  ): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    if (Looper.myLooper() == Looper.getMainLooper()) {
      return dispatchWandDragOnMain(phase, normX, normY)
    }
    return mainHandler.post {
      runCatching { dispatchWandDragOnMain(phase, normX, normY) }
        .onFailure { Log.w(TAG, "Failed dispatching wand drag", it) }
    }
  }

  private fun clearActiveDragStateOnMain() {
    mainHandler.removeCallbacks(dragKeepaliveRunnable)
    dragGeneration += 1L
    activeDragStroke = null
    dragInFlight = false
    dragStartPx = 0f
    dragStartPy = 0f
    dragLastMoveMs = 0L
    dragVxPxPerSec = 0f
    dragVyPxPerSec = 0f
    dragPeakVxPxPerSec = 0f
    dragPeakVxAtMs = 0L
    dragLastStrokeSentMs = 0L
    hasPendingDragTarget = false
    pendingDragPx = 0f
    pendingDragPy = 0f
    pendingDragEnd = false
  }

  private fun scheduleDragKeepaliveOnMain(nowMs: Long = SystemClock.uptimeMillis()) {
    mainHandler.removeCallbacks(dragKeepaliveRunnable)
    if (activeDragStroke == null || dragInFlight) return
    val elapsed = nowMs - dragLastStrokeSentMs
    val delayMs =
      (WandDragPhysics.KEEPALIVE_INTERVAL_MS - elapsed)
        .coerceIn(32L, WandDragPhysics.KEEPALIVE_INTERVAL_MS)
    mainHandler.postDelayed(dragKeepaliveRunnable, delayMs)
  }

  private fun dispatchWandDragOnMain(
    phase: com.example.vision.WandDragPhase,
    normX: Float,
    normY: Float,
  ): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    _lastDispatchError.value = null
    val bounds = getScreenBoundsPx()
    val safeBounds = getSafeInteractiveBoundsPx(bounds)
    val (px, py) = resolveClampedScreenPoint(normX, normY, bounds, safeBounds)

    when (phase) {
      com.example.vision.WandDragPhase.START -> {
        clearActiveDragStateOnMain()
        val nowMs = SystemClock.uptimeMillis()
        val path = Path().apply { moveTo(px, py) }
        val stroke =
          GestureDescription.StrokeDescription(
            path,
            0L,
            WandDragPhysics.START_STROKE_DURATION_MS,
            true,
          )
        val generation = dragGeneration
        activeDragStroke = stroke
        dragInFlight = true
        dragStartPx = px
        dragStartPy = py
        dragLastPx = px
        dragLastPy = py
        dragLastMoveMs = nowMs
        dragVxPxPerSec = 0f
        dragVyPxPerSec = 0f
        dragPeakVxPxPerSec = 0f
        dragPeakVxAtMs = 0L
        dragLastStrokeSentMs = nowMs
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched =
          runCatching { dispatchGesture(gesture, buildDragGestureCallback(generation), mainHandler) }
            .getOrDefault(false)
        if (!dispatched) {
          clearActiveDragStateOnMain()
        }
        return dispatched
      }

      com.example.vision.WandDragPhase.MOVE -> {
        if (activeDragStroke == null) return false
        pendingDragPx = px
        pendingDragPy = py
        hasPendingDragTarget = true
        if (!dragInFlight) {
          flushPendingDragSegmentOnMain()
        }
        return true
      }

      com.example.vision.WandDragPhase.END -> {
        if (activeDragStroke == null) {
          clearActiveDragStateOnMain()
          return false
        }
        pendingDragPx = px
        pendingDragPy = py
        hasPendingDragTarget = true
        pendingDragEnd = true
        if (!dragInFlight) {
          flushPendingDragSegmentOnMain()
        }
        return true
      }
    }
  }

  private fun flushPendingDragSegmentOnMain(forceKeepalive: Boolean = false) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      clearActiveDragStateOnMain()
      return
    }
    mainHandler.removeCallbacks(dragKeepaliveRunnable)
    val currentStroke = activeDragStroke ?: run {
      clearActiveDragStateOnMain()
      return
    }
    val ending = pendingDragEnd
    if (!ending && !hasPendingDragTarget && !forceKeepalive) {
      scheduleDragKeepaliveOnMain()
      return
    }

    val targetPx = if (hasPendingDragTarget) pendingDragPx else dragLastPx
    val targetPy = if (hasPendingDragTarget) pendingDragPy else dragLastPy
    hasPendingDragTarget = false

    val nowMs = SystemClock.uptimeMillis()
    val dist = hypot(targetPx - dragLastPx, targetPy - dragLastPy)
    if (!ending && dist < 1.5f) {
      val needsKeepalive = forceKeepalive || nowMs - dragLastStrokeSentMs >= WandDragPhysics.KEEPALIVE_INTERVAL_MS
      if (!needsKeepalive) {
        scheduleDragKeepaliveOnMain(nowMs)
        return
      }
    }

    if (dist >= 1.5f) {
      val dtMs = (nowMs - dragLastMoveMs).coerceAtLeast(1L)
      val (nvx, nvy) =
        WandDragPhysics.updateDragVelocity(
          prevVx = dragVxPxPerSec,
          prevVy = dragVyPxPerSec,
          dx = targetPx - dragLastPx,
          dy = targetPy - dragLastPy,
          dtMs = dtMs,
        )
      dragVxPxPerSec = nvx
      dragVyPxPerSec = nvy
      dragLastMoveMs = nowMs
      val totalDx = targetPx - dragStartPx
      if (
        nvx * totalDx > 0f &&
          (nowMs - dragPeakVxAtMs > 240L ||
            dragPeakVxPxPerSec * nvx <= 0f ||
            abs(nvx) >= abs(dragPeakVxPxPerSec))
      ) {
        dragPeakVxPxPerSec = nvx
        dragPeakVxAtMs = nowMs
      }
    }

    val endPlan =
      if (ending) {
        val safeBounds = getSafeInteractiveBoundsPx()
        val (dvx, dvy) =
          WandDragPhysics.decayVelocity(
            vx = dragVxPxPerSec,
            vy = dragVyPxPerSec,
            idleMs = (nowMs - dragLastMoveMs).coerceAtLeast(0L),
          )
        val alignedPeakVx =
          if (
            nowMs - dragPeakVxAtMs <= 260L &&
              dragPeakVxPxPerSec * (targetPx - dragStartPx) > 0f
          ) {
            dragPeakVxPxPerSec
          } else {
            0f
          }
        WandDragPhysics.planDragEndStroke(
          startPx = dragStartPx,
          startPy = dragStartPy,
          endPx = targetPx,
          endPy = targetPy,
          vxPxPerSec = dvx,
          vyPxPerSec = dvy,
          boundsLeft = safeBounds.left.toFloat(),
          boundsTop = safeBounds.top.toFloat(),
          boundsRight = safeBounds.right.toFloat(),
          boundsBottom = safeBounds.bottom.toFloat(),
          peakAlignedVxPxPerSec = alignedPeakVx,
        )
      } else {
        null
      }

    val completionDir =
      if (targetPx - dragStartPx < 0f) SwipeDirection.RIGHT_TO_LEFT
      else SwipeDirection.LEFT_TO_RIGHT
    val completionSwipe =
      if (endPlan != null && endPlan.needsSwipeCompletion) completionDir else null
    val completionTargetPy = endPlan?.targetPy ?: targetPy
    val snapHasHorizontalSwitch =
      endPlan != null && (endPlan.hasFlingTail || endPlan.needsSwipeCompletion)

    val path =
      Path().apply {
        moveTo(dragLastPx, dragLastPy)
        if (dist >= 0.5f) {
          lineTo(targetPx, targetPy)
        }
        if (endPlan != null && endPlan.hasFlingTail) {
          val tailDist = hypot(endPlan.targetPx - targetPx, endPlan.targetPy - targetPy)
          if (tailDist >= 1f) {
            lineTo(endPlan.targetPx, endPlan.targetPy)
          }
        }
      }
    val finalPx = endPlan?.targetPx ?: targetPx
    val finalPy = endPlan?.targetPy ?: targetPy
    dragLastPx = finalPx
    dragLastPy = finalPy

    val generation = dragGeneration
    val segmentDurationMs = endPlan?.durationMs ?: WandDragPhysics.SEGMENT_DURATION_MS
    val nextStroke =
      runCatching { currentStroke.continueStroke(path, 0L, segmentDurationMs, !ending) }.getOrNull()
    if (nextStroke == null) {
      clearActiveDragStateOnMain()
      if (ending && snapHasHorizontalSwitch) {
        dispatchSwipe(
          direction = completionDir,
          durationMs = WandDragPhysics.COMPLETION_SWIPE_DURATION_MS,
          targetPy = completionTargetPy,
        )
      }
      return
    }
    activeDragStroke = if (ending) null else nextStroke
    pendingDragEnd = false
    dragInFlight = !ending
    dragLastStrokeSentMs = nowMs
    val gesture = GestureDescription.Builder().addStroke(nextStroke).build()
    val ok =
      runCatching {
          dispatchGesture(
            gesture,
            if (ending) {
              buildGestureCallback(
                completionSwipe = completionSwipe,
                completionTargetPy = completionTargetPy,
                cancelFallbackSwipe = if (snapHasHorizontalSwitch) completionDir else null,
              )
            } else {
              buildDragGestureCallback(generation)
            },
            mainHandler,
          )
        }
        .getOrDefault(false)
    if (!ok) {
      clearActiveDragStateOnMain()
      if (ending && snapHasHorizontalSwitch) {
        dispatchSwipe(
          direction = completionDir,
          durationMs = WandDragPhysics.COMPLETION_SWIPE_DURATION_MS,
          targetPy = completionTargetPy,
        )
      }
    } else if (ending) {
      dragStartPx = 0f
      dragStartPy = 0f
      dragVxPxPerSec = 0f
      dragVyPxPerSec = 0f
      dragPeakVxPxPerSec = 0f
      dragPeakVxAtMs = 0L
      dragLastMoveMs = 0L
    }
  }

  private fun buildDragGestureCallback(generation: Long): GestureResultCallback =
    object : GestureResultCallback() {
      override fun onCompleted(gestureDescription: GestureDescription?) {
        if (generation != dragGeneration) return
        dragInFlight = false
        if (activeDragStroke != null) {
          if (hasPendingDragTarget || pendingDragEnd) {
            flushPendingDragSegmentOnMain()
          } else {
            scheduleDragKeepaliveOnMain()
          }
        }
      }

      override fun onCancelled(gestureDescription: GestureDescription?) {
        if (generation != dragGeneration) return
        val safeBounds = getSafeInteractiveBoundsPx()
        val endX = if (hasPendingDragTarget) pendingDragPx else dragLastPx
        val endY = if (hasPendingDragTarget) pendingDragPy else dragLastPy
        val hadActiveDrag = activeDragStroke != null && dragStartPx > 0f
        val cancelPlan =
          if (hadActiveDrag) {
            val totalDx = endX - dragStartPx
            val alignedPeakVx =
              if (dragPeakVxPxPerSec * totalDx > 0f) dragPeakVxPxPerSec else 0f
            WandDragPhysics.planDragEndStroke(
              startPx = dragStartPx,
              startPy = dragStartPy,
              endPx = endX,
              endPy = endY,
              vxPxPerSec = dragVxPxPerSec,
              vyPxPerSec = dragVyPxPerSec,
              boundsLeft = safeBounds.left.toFloat(),
              boundsTop = safeBounds.top.toFloat(),
              boundsRight = safeBounds.right.toFloat(),
              boundsBottom = safeBounds.bottom.toFloat(),
              peakAlignedVxPxPerSec = alignedPeakVx,
            )
          } else {
            null
          }
        val shouldCompleteOnCancel =
          cancelPlan != null && (cancelPlan.hasFlingTail || cancelPlan.needsSwipeCompletion)
        val fallbackDir =
          if (endX - dragStartPx < 0f) SwipeDirection.RIGHT_TO_LEFT else SwipeDirection.LEFT_TO_RIGHT
        clearActiveDragStateOnMain()
        if (shouldCompleteOnCancel && cancelPlan != null) {
          mainHandler.post {
            if (instance !== this@GestureControlAccessibilityService) return@post
            dispatchSwipe(
              direction = fallbackDir,
              durationMs = WandDragPhysics.COMPLETION_SWIPE_DURATION_MS,
              targetPy = cancelPlan.targetPy,
            )
          }
        }
      }
    }

  fun executeAction(action: DeviceAction): Boolean {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      return executeActionOnMain(action)
    }
    val result = AtomicBoolean(false)
    val latch = CountDownLatch(1)
    val posted =
      mainHandler.post {
        try {
          result.set(executeActionOnMain(action))
        } catch (t: Throwable) {
          Log.w(TAG, "Failed executing accessibility action $action", t)
          result.set(false)
        } finally {
          latch.countDown()
        }
      }
    if (!posted) return false
    return runCatching {
        latch.await(450L, TimeUnit.MILLISECONDS)
        result.get()
      }
      .getOrDefault(false)
  }

  private fun executeActionOnMain(action: DeviceAction): Boolean {
    _lastDispatchError.value = null
    return when (action) {
      DeviceAction.GLOBAL_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
      DeviceAction.GLOBAL_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
      DeviceAction.GLOBAL_RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
      DeviceAction.GLOBAL_NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
      DeviceAction.GLOBAL_QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
      DeviceAction.GLOBAL_LOCK_SCREEN ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
          false
        }
      DeviceAction.GLOBAL_SCREENSHOT ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
          false
        }
      DeviceAction.TOUCH_SWIPE_LEFT -> dispatchSwipe(SwipeDirection.RIGHT_TO_LEFT)
      DeviceAction.TOUCH_SWIPE_RIGHT -> dispatchSwipe(SwipeDirection.LEFT_TO_RIGHT)
      DeviceAction.TOUCH_SCROLL_DOWN -> dispatchSwipe(SwipeDirection.UP_TO_SCROLL_DOWN)
      DeviceAction.TOUCH_SCROLL_UP -> dispatchSwipe(SwipeDirection.DOWN_TO_SCROLL_UP)
      DeviceAction.TOUCH_CENTER_TAP -> dispatchCenterTap()
      else -> false
    }
  }

  @VisibleForTesting
  internal fun onServiceConnectedForTest() = onServiceConnected()

  private fun getScreenBoundsPx(): Rect {
    cachedScreenBoundsPx?.let { return it }
    val wm = windowManager ?: (getSystemService(WindowManager::class.java).also { windowManager = it })
    if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val metricsBounds = runCatching { wm.maximumWindowMetrics.bounds }.getOrNull()
      if (metricsBounds != null && metricsBounds.width() > 0 && metricsBounds.height() > 0) {
        return metricsBounds.also { cachedScreenBoundsPx = it }
      }
    }
    val dmService =
      displayManager ?: (getSystemService(DisplayManager::class.java).also { displayManager = it })
    val defaultDisplay = dmService?.getDisplay(Display.DEFAULT_DISPLAY)
    if (defaultDisplay != null) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val displayBounds =
          runCatching {
              createDisplayContext(defaultDisplay)
                .getSystemService(WindowManager::class.java)
                ?.maximumWindowMetrics
                ?.bounds
            }
            .getOrNull()
        if (displayBounds != null && displayBounds.width() > 0 && displayBounds.height() > 0) {
          return displayBounds.also { cachedScreenBoundsPx = it }
        }
      }
      val dm = DisplayMetrics()
      @Suppress("DEPRECATION")
      runCatching { defaultDisplay.getRealMetrics(dm) }
      if (dm.widthPixels > 0 && dm.heightPixels > 0) {
        return Rect(0, 0, dm.widthPixels, dm.heightPixels).also { cachedScreenBoundsPx = it }
      }
    }
    val resDm = resources.displayMetrics
    if (resDm.widthPixels > 0 && resDm.heightPixels > 0) {
      return Rect(0, 0, resDm.widthPixels, resDm.heightPixels)
    }
    val sysDm = android.content.res.Resources.getSystem().displayMetrics
    return Rect(0, 0, sysDm.widthPixels.coerceAtLeast(1080), sysDm.heightPixels.coerceAtLeast(1920))
  }

  private fun getSafeInteractiveBoundsPx(rawBounds: Rect = getScreenBoundsPx()): Rect {
    cachedSafeInteractiveBoundsPx?.let { return it }
    val wm = windowManager ?: (getSystemService(WindowManager::class.java).also { windowManager = it })
    val density = resources.displayMetrics.density.coerceAtLeast(1f)
    var navRect = Rect()
    var gestureRect = Rect()
    var cutoutRect = Rect()
    if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val insets = runCatching { wm.maximumWindowMetrics.windowInsets }.getOrNull()
      if (insets != null) {
        val nav = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        navRect = Rect(nav.left, nav.top, nav.right, nav.bottom)
        val sysGest = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures())
        gestureRect = Rect(sysGest.left, sysGest.top, sysGest.right, sysGest.bottom)
        val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        cutoutRect = Rect(cutout.left, cutout.top, cutout.right, cutout.bottom)
      }
    }
    return computeSafeInteractiveBounds(
      rawBounds = rawBounds,
      navInsets = navRect,
      gestureInsets = gestureRect,
      cutoutInsets = cutoutRect,
      density = density,
    ).also { cachedSafeInteractiveBoundsPx = it }
  }

  private fun resolveClampedScreenPoint(
    normX: Float,
    normY: Float,
    rawBounds: Rect = getScreenBoundsPx(),
    safeBounds: Rect = getSafeInteractiveBoundsPx(rawBounds),
  ): Pair<Float, Float> {
    val width = rawBounds.width().toFloat().coerceAtLeast(320f)
    val height = rawBounds.height().toFloat().coerceAtLeast(480f)
    val safeLeft = safeBounds.left.toFloat().coerceAtLeast(rawBounds.left + 1f)
    val safeRight =
      safeBounds.right.toFloat().coerceAtMost(rawBounds.right - 1f).coerceAtLeast(safeLeft + 1f)
    val safeTop = safeBounds.top.toFloat().coerceAtLeast(rawBounds.top + 1f)
    val safeBottom =
      safeBounds.bottom.toFloat().coerceAtMost(rawBounds.bottom - 1f).coerceAtLeast(safeTop + 1f)

    val px = (rawBounds.left + normX.coerceIn(0f, 1f) * width).coerceIn(safeLeft, safeRight)
    val py = (rawBounds.top + normY.coerceIn(0f, 1f) * height).coerceIn(safeTop, safeBottom)
    return px to py
  }

  @VisibleForTesting
  internal fun computeSafeInteractiveBounds(
    rawBounds: Rect,
    navInsets: Rect,
    gestureInsets: Rect,
    cutoutInsets: Rect,
    density: Float,
  ): Rect {
    val safeDensity = density.coerceAtLeast(1f)
    val minSideMarginPx = (20f * safeDensity).roundToInt()
    val minBottomMarginPx = (28f * safeDensity).roundToInt()
    val minTopMarginPx = (6f * safeDensity).roundToInt()

    val leftInset = maxOf(minSideMarginPx, navInsets.left, gestureInsets.left, cutoutInsets.left)
    val rightInset = maxOf(minSideMarginPx, navInsets.right, gestureInsets.right, cutoutInsets.right)
    val bottomInset = maxOf(minBottomMarginPx, navInsets.bottom, gestureInsets.bottom)
    val topInset = maxOf(minTopMarginPx, cutoutInsets.top / 2, navInsets.top / 2)

    val minWidthPx = (96f * safeDensity).roundToInt()
    val minHeightPx = (96f * safeDensity).roundToInt()

    var left = rawBounds.left + leftInset
    var right = rawBounds.right - rightInset
    if (right - left < minWidthPx) {
      val fallbackSide = (rawBounds.width() * 0.04f).roundToInt().coerceAtLeast(1)
      left = rawBounds.left + fallbackSide
      right = (rawBounds.right - fallbackSide).coerceAtLeast(left + 2)
    }

    var top = rawBounds.top + topInset
    var bottom = rawBounds.bottom - bottomInset
    if (bottom - top < minHeightPx) {
      val fallbackVert = (rawBounds.height() * 0.05f).roundToInt().coerceAtLeast(1)
      top = rawBounds.top + fallbackVert
      bottom = (rawBounds.bottom - fallbackVert).coerceAtLeast(top + 2)
    }

    return Rect(left, top, right, bottom)
  }

  private enum class SwipeDirection {
    UP_TO_SCROLL_DOWN,
    DOWN_TO_SCROLL_UP,
    RIGHT_TO_LEFT,
    LEFT_TO_RIGHT,
  }

  private fun buildGestureCallback(
    completionSwipe: SwipeDirection? = null,
    completionTargetPy: Float? = null,
    cancelFallbackSwipe: SwipeDirection? = null,
  ): GestureResultCallback =
    object : GestureResultCallback() {
      override fun onCompleted(gestureDescription: GestureDescription?) {
        _lastDispatchError.value = null
        if (completionSwipe != null) {
          mainHandler.post {
            if (instance !== this@GestureControlAccessibilityService) return@post
            dispatchSwipe(
              direction = completionSwipe,
              durationMs = WandDragPhysics.COMPLETION_SWIPE_DURATION_MS,
              targetPy = completionTargetPy,
            )
          }
        }
      }

      override fun onCancelled(gestureDescription: GestureDescription?) {
        val interactive =
          runCatching { getSystemService(PowerManager::class.java)?.isInteractive != false }
            .getOrDefault(true)
        if (cancelFallbackSwipe != null && interactive && instance === this@GestureControlAccessibilityService) {
          mainHandler.post {
            if (instance !== this@GestureControlAccessibilityService) return@post
            dispatchSwipe(
              direction = cancelFallbackSwipe,
              durationMs = WandDragPhysics.COMPLETION_SWIPE_DURATION_MS,
              targetPy = completionTargetPy,
            )
          }
          return
        }
        _lastDispatchError.value = "Gesto táctil cancelado por el sistema o pantalla bloqueada"
        Log.w(TAG, "dispatchGesture cancelled by system")
      }
    }

  private fun dispatchSwipe(
    direction: SwipeDirection,
    durationMs: Long = 280L,
    targetPy: Float? = null,
  ): Boolean {
    val bounds = getScreenBoundsPx()
    val safeBounds = getSafeInteractiveBoundsPx(bounds)
    val safeW = safeBounds.width().toFloat().coerceAtLeast(240f)
    val safeH = safeBounds.height().toFloat().coerceAtLeast(240f)
    val cx = safeBounds.left + safeW * 0.5f
    val cy =
      if (targetPy != null && targetPy.isFinite()) {
        targetPy.coerceIn(safeBounds.top + safeH * 0.08f, safeBounds.bottom - safeH * 0.08f)
      } else {
        safeBounds.top + safeH * 0.5f
      }

    val path = Path()
    when (direction) {
      SwipeDirection.UP_TO_SCROLL_DOWN -> {
        path.moveTo(cx, safeBounds.top + safeH * 0.74f)
        path.lineTo(cx, safeBounds.top + safeH * 0.26f)
      }
      SwipeDirection.DOWN_TO_SCROLL_UP -> {
        path.moveTo(cx, safeBounds.top + safeH * 0.28f)
        path.lineTo(cx, safeBounds.top + safeH * 0.76f)
      }
      SwipeDirection.RIGHT_TO_LEFT -> {
        path.moveTo(safeBounds.left + safeW * 0.80f, cy)
        path.lineTo(safeBounds.left + safeW * 0.20f, cy)
      }
      SwipeDirection.LEFT_TO_RIGHT -> {
        path.moveTo(safeBounds.left + safeW * 0.20f, cy)
        path.lineTo(safeBounds.left + safeW * 0.80f, cy)
      }
    }

    val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return runCatching { dispatchGesture(gesture, buildGestureCallback(), mainHandler) }
      .getOrDefault(false)
  }

  private fun dispatchCenterTap(): Boolean {
    val bounds = getScreenBoundsPx()
    val cx = bounds.left + bounds.width().toFloat().coerceAtLeast(320f) * 0.5f
    val cy = bounds.top + bounds.height().toFloat().coerceAtLeast(480f) * 0.5f
    val path = Path().apply { moveTo(cx, cy) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return runCatching { dispatchGesture(gesture, buildGestureCallback(), mainHandler) }
      .getOrDefault(false)
  }

  private inner class WandCursorOverlayView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var isVisibleCursor = false
    private var targetNormX = 0.5f
    private var targetNormY = 0.5f
    private var sampleVx = 0f
    private var sampleVy = 0f
    private var sampleUpdatedMs = 0L
    private var sampleSourceMs = 0L
    private var renderNormX = 0.5f
    private var renderNormY = 0.5f
    private var hasRenderPos = false
    private var lastDrawMs = 0L
    private var isClickLocked = false
    private var isDragging = false
    private var actionProgress = 0f

    private var rippleStartMs = 0L
    private var rippleNormX = 0.5f
    private var rippleNormY = 0.5f
    private val rippleDurationMs = 280L
    private val locationOnScreen = IntArray(2)
    private val arcRect = RectF()

    private val haloPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
      }

    private val shadowRingPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        color = Color.argb(155, 0, 0, 0)
      }

    private val ringPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
      }

    private val actionArcPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3.6f * density
        color = Color.rgb(48, 209, 88)
      }

    private val dotPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
      }

    private val ripplePaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
      }

    fun setCursorState(
      visible: Boolean,
      normX: Float,
      normY: Float,
      isClickLocked: Boolean,
      actionProgress: Float,
      isDragging: Boolean,
      sourceTimestampMs: Long = 0L,
    ) {
      val now = SystemClock.uptimeMillis()
      val effectiveSourceMs = if (sourceTimestampMs > 0L) sourceTimestampMs else now
      if (!visible) {
        hasRenderPos = false
        lastDrawMs = 0L
        sampleVx = 0f
        sampleVy = 0f
        sampleUpdatedMs = 0L
        sampleSourceMs = 0L
      } else if (!hasRenderPos) {
        renderNormX = normX
        renderNormY = normY
        hasRenderPos = true
        sampleVx = 0f
        sampleVy = 0f
        sampleUpdatedMs = now
        sampleSourceMs = effectiveSourceMs
      } else if (isClickLocked) {
        sampleVx = 0f
        sampleVy = 0f
        sampleUpdatedMs = now
        sampleSourceMs = effectiveSourceMs
      } else {
        val dtSampleSec =
          if (sampleSourceMs > 0L && effectiveSourceMs > sampleSourceMs) {
            (effectiveSourceMs - sampleSourceMs) / 1000f
          } else {
            (now - sampleUpdatedMs) / 1000f
          }
        if (sampleUpdatedMs > 0L && dtSampleSec in 0.004f..0.16f) {
          val clampedVx = ((normX - targetNormX) / dtSampleSec).coerceIn(-2.6f, 2.6f)
          val clampedVy = ((normY - targetNormY) / dtSampleSec).coerceIn(-2.6f, 2.6f)
          val blend = (dtSampleSec / 0.036f).coerceIn(0.28f, 0.72f)
          sampleVx = sampleVx * (1f - blend) + clampedVx * blend
          sampleVy = sampleVy * (1f - blend) + clampedVy * blend
          sampleUpdatedMs = now
          sampleSourceMs = effectiveSourceMs
        } else if (sampleUpdatedMs > 0L && dtSampleSec > 0.16f && dtSampleSec <= 0.35f) {
          val decay = exp(-(dtSampleSec - 0.16f) * 14f)
          sampleVx *= decay
          sampleVy *= decay
          sampleUpdatedMs = now
          sampleSourceMs = effectiveSourceMs
        } else if (sampleUpdatedMs > 0L && dtSampleSec < 0.004f) {
          if (effectiveSourceMs > sampleSourceMs || normX != targetNormX || normY != targetNormY) {
            sampleUpdatedMs = now
            sampleSourceMs = maxOf(sampleSourceMs, effectiveSourceMs)
          }
        } else {
          sampleVx = 0f
          sampleVy = 0f
          sampleUpdatedMs = now
          sampleSourceMs = effectiveSourceMs
        }
      }
      this.isVisibleCursor = visible
      this.targetNormX = normX
      this.targetNormY = normY
      this.isClickLocked = isClickLocked
      this.isDragging = isDragging
      this.actionProgress = actionProgress
      postInvalidateOnAnimation()
    }

    fun triggerClickRipple(normX: Float, normY: Float) {
      this.rippleNormX = normX
      this.rippleNormY = normY
      this.rippleStartMs = SystemClock.uptimeMillis()
      postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      val bounds = getScreenBoundsPx()
      val fullW = bounds.width().toFloat().coerceAtLeast(width.toFloat().coerceAtLeast(320f))
      val fullH = bounds.height().toFloat().coerceAtLeast(height.toFloat().coerceAtLeast(480f))
      getLocationOnScreen(locationOnScreen)
      val offsetX = bounds.left - locationOnScreen[0].toFloat()
      val offsetY = bounds.top - locationOnScreen[1].toFloat()

      val nowUptime = SystemClock.uptimeMillis()
      val rippleElapsed = nowUptime - rippleStartMs
      if (rippleStartMs > 0L && rippleElapsed in 0L..rippleDurationMs) {
        val t = rippleElapsed / rippleDurationMs.toFloat()
        val rx = offsetX + rippleNormX * fullW
        val ry = offsetY + rippleNormY * fullH
        val rRadius = (16f + 34f * t) * density
        ripplePaint.color = Color.argb(((1f - t) * 235f).toInt().coerceIn(0, 255), 48, 209, 88)
        canvas.drawCircle(rx, ry, rRadius, ripplePaint)
        postInvalidateOnAnimation()
      }

      if (!isVisibleCursor) return

      val dtSec =
        if (lastDrawMs > 0L) ((nowUptime - lastDrawMs) / 1000f).coerceIn(0.001f, 0.05f)
        else 0.016f
      lastDrawMs = nowUptime

      val sinceSampleSec =
        if (sampleUpdatedMs > 0L) ((nowUptime - sampleUpdatedMs) / 1000f).coerceAtLeast(0f) else 1f
      val speed = hypot(sampleVx, sampleVy)
      val leadSec =
        if (!isClickLocked && sinceSampleSec < 0.115f && speed > 0.04f) {
          val speedScale = ((speed - 0.04f) / 0.10f).coerceIn(0f, 1f)
          val baseLead =
            if (sinceSampleSec <= 0.042f) {
              min(0.011f, sinceSampleSec * 0.42f)
            } else {
              0.011f * (1f - (sinceSampleSec - 0.042f) / (0.115f - 0.042f))
            }
          baseLead.coerceAtLeast(0f) * speedScale
        } else {
          0f
        }
      val safeBounds = getSafeInteractiveBoundsPx(bounds)
      val minNormX = ((safeBounds.left - bounds.left) / fullW).coerceIn(0.005f, 0.25f)
      val maxNormX = ((safeBounds.right - bounds.left) / fullW).coerceIn(0.75f, 0.995f)
      val minNormY = ((safeBounds.top - bounds.top) / fullH).coerceIn(0.005f, 0.25f)
      val maxNormY = ((safeBounds.bottom - bounds.top) / fullH).coerceIn(0.75f, 0.995f)
      val tx = (targetNormX + sampleVx * leadSec).coerceIn(minNormX, maxNormX)
      val ty = (targetNormY + sampleVy * leadSec).coerceIn(minNormY, maxNormY)

      val alpha = 1f - exp(-dtSec * 44f)
      val dx = tx - renderNormX
      val dy = ty - renderNormY
      val dist = hypot(dx, dy)
      if (dist > 0.00012f || leadSec > 0f) {
        renderNormX += dx * alpha
        renderNormY += dy * alpha
        postInvalidateOnAnimation()
      } else {
        renderNormX = tx
        renderNormY = ty
      }

      val cx = offsetX + renderNormX * fullW
      val cy = offsetY + renderNormY * fullH
      val outerRadius =
        (if (isDragging) 14.5f else if (isClickLocked) 15.5f else 17.5f) * density
      val accentColor =
        when {
          isDragging -> Color.rgb(255, 179, 64)
          isClickLocked -> Color.rgb(48, 209, 88)
          else -> Color.rgb(245, 245, 247)
        }

      haloPaint.color =
        when {
          isDragging -> Color.argb(74, 255, 179, 64)
          isClickLocked -> Color.argb(68, 48, 209, 88)
          else -> Color.argb(44, 245, 245, 247)
        }
      canvas.drawCircle(cx, cy, outerRadius + (if (isDragging) 7f else 5f) * density, haloPaint)

      canvas.drawCircle(cx, cy, outerRadius, shadowRingPaint)

      ringPaint.color =
        Color.argb(238, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
      canvas.drawCircle(cx, cy, outerRadius, ringPaint)

      if (actionProgress > 0.04f && !isDragging) {
        val arcR = outerRadius + 4.5f * density
        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        canvas.drawArc(arcRect, -90f, 360f * actionProgress.coerceIn(0f, 1f), false, actionArcPaint)
      }

      dotPaint.color =
        when {
          isDragging -> Color.rgb(255, 179, 64)
          isClickLocked -> Color.rgb(48, 209, 88)
          else -> Color.rgb(245, 245, 247)
        }
      canvas.drawCircle(
        cx,
        cy,
        (if (isDragging) 5.2f else if (isClickLocked) 4.8f else 3.8f) * density,
        dotPaint,
      )
    }
  }
}
