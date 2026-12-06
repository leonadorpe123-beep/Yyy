package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.GesturePreferencesRepository
import com.example.model.GestureType
import com.example.model.WandPointerMode
import com.example.ui.MainUiState
import com.example.ui.components.CameraHudView
import com.example.ui.components.icon
import com.example.ui.theme.LocalGestoColors
import com.example.vision.HandModelState

private enum class GestoScreenTab(
  val label: String,
  val sheetTitle: String,
  val sheetSubtitle: String,
  val testTag: String,
) {
  CAMERA("Cámara", "Cámara", "Visor en vivo", "nav_tab_camera"),
  CONTROLS("Controles", "Controles", "Modos y funcionamiento", "nav_tab_controls"),
  GUIDE("Guía", "Guía", "Gestos, puntero y modos", "nav_tab_guide"),
  AUTH("Autorización", "Autorización", "Permisos del sistema", "nav_tab_auth"),
}

@Composable
fun DetectorScreen(
  uiState: MainUiState,
  isWideLayout: Boolean,
  suppressAutoStart: Boolean = false,
  onStartDetector: (LifecycleOwner) -> Unit,
  onAutoStartDetector: (LifecycleOwner) -> Unit = onStartDetector,
  onStopDetector: (LifecycleOwner) -> Unit,
  onToggleSoftPause: () -> Unit,
  onToggleBackground: (Boolean) -> Unit,
  onDownloadHandModel: () -> Unit,
  onCancelDownloadHandModel: () -> Unit = {},
  onChangeWandMode: (WandPointerMode) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val activityLifecycleOwner = (context as? LifecycleOwner) ?: lifecycleOwner

  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }

  var hasNotificationPermission by remember {
    mutableStateOf(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    )
  }

  var showAccessibilityDialog by rememberSaveable { mutableStateOf(false) }
  var showNotificationDeniedDialog by rememberSaveable { mutableStateOf(false) }
  var notifDialogFromBackground by rememberSaveable { mutableStateOf(false) }
  var pendingBackgroundAfterCameraPerm by rememberSaveable { mutableStateOf(false) }
  var pendingNotificationFlow by rememberSaveable { mutableStateOf(false) }

  val notificationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      pendingNotificationFlow = false
      hasNotificationPermission = granted
      if (granted) {
        if (notifDialogFromBackground && hasCameraPermission) {
          onToggleBackground(true)
        }
      } else {
        showNotificationDeniedDialog = true
      }
    }

  val cameraLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasCameraPermission = granted
      val wantsBg = pendingBackgroundAfterCameraPerm
      pendingBackgroundAfterCameraPerm = false
      if (granted) {
        if (wantsBg) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notifDialogFromBackground = true
            pendingNotificationFlow = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          } else {
            onToggleBackground(true)
          }
        } else {
          onStartDetector(activityLifecycleOwner)
        }
      }
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        hasCameraPermission =
          ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        hasNotificationPermission =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
          } else {
            true
          }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(
    hasCameraPermission,
    suppressAutoStart,
    pendingNotificationFlow,
    showNotificationDeniedDialog,
    uiState.isStateHydrated,
    uiState.isDetectorActive,
    uiState.isBackgroundRunning,
    uiState.isCameraTransitioning,
    uiState.isCameraYielded,
    uiState.cameraError,
    uiState.userStoppedDetector,
  ) {
    if (
      uiState.isStateHydrated &&
        hasCameraPermission &&
        !suppressAutoStart &&
        !pendingNotificationFlow &&
        !showNotificationDeniedDialog &&
        !uiState.isDetectorActive &&
        !uiState.isBackgroundRunning &&
        !uiState.isCameraTransitioning &&
        !uiState.isCameraYielded &&
        uiState.cameraError == null &&
        !uiState.userStoppedDetector
    ) {
      onAutoStartDetector(activityLifecycleOwner)
    }
  }

  if (showAccessibilityDialog) {
    val isDisconnectedInSystem =
      !uiState.isAccessibilityEnabled && uiState.isAccessibilitySettingEnabled
    AlertDialog(
      onDismissRequest = { showAccessibilityDialog = false },
      containerColor = Color(0xFF0E0E10),
      titleContentColor = Color(0xFFF5F5F7),
      textContentColor = Color(0xFFA8A6A0),
      icon = {
        Icon(
          imageVector = Icons.Rounded.AccessibilityNew,
          contentDescription = null,
          tint = Color(0xFFF5F5F7),
        )
      },
      title = {
        Text(
          stringResource(
            if (isDisconnectedInSystem) R.string.accessibility_disconnected_title
            else R.string.dialog_accessibility_title
          )
        )
      },
      text = {
        Text(
          stringResource(
            if (isDisconnectedInSystem) R.string.dialog_accessibility_disconnected_body
            else R.string.dialog_accessibility_body
          )
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showAccessibilityDialog = false
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
          },
          shape = CircleShape,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = Color(0xFFF5F5F7),
              contentColor = Color(0xFF09090B),
            ),
          modifier = Modifier.testTag("open_accessibility_settings_button"),
        ) {
          Text(stringResource(R.string.action_go_to_settings))
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(
            onClick = { showAccessibilityDialog = false },
            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFA8A6A0)),
          ) {
            Text(stringResource(R.string.action_cancel))
          }
          TextButton(
            onClick = {
              showAccessibilityDialog = false
              context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                  data = Uri.fromParts("package", context.packageName, null)
                }
              )
            },
            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFF5F5F7)),
            modifier = Modifier.testTag("open_app_battery_settings_button"),
          ) {
            Text(stringResource(R.string.action_app_battery_settings))
          }
        }
      },
    )
  }

  if (showNotificationDeniedDialog) {
    AlertDialog(
      onDismissRequest = { showNotificationDeniedDialog = false },
      containerColor = Color(0xFF0E0E10),
      titleContentColor = Color(0xFFF5F5F7),
      textContentColor = Color(0xFFA8A6A0),
      icon = {
        Icon(
          imageVector = Icons.Rounded.NotificationsActive,
          contentDescription = null,
          tint = LocalGestoColors.current.amberPulse,
        )
      },
      title = { Text(stringResource(R.string.dialog_notification_denied_title)) },
      text = { Text(stringResource(R.string.dialog_notification_denied_body)) },
      confirmButton = {
        Button(
          onClick = {
            showNotificationDeniedDialog = false
            context.startActivity(
              Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
              }
            )
          },
          shape = CircleShape,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = Color(0xFFF5F5F7),
              contentColor = Color(0xFF09090B),
            ),
          modifier = Modifier.testTag("open_notification_settings_button"),
        ) {
          Text(stringResource(R.string.action_open_settings))
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(
            onClick = { showNotificationDeniedDialog = false },
            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFA8A6A0)),
            modifier = Modifier.testTag("cancel_background_notif_button"),
          ) {
            Text(
              if (notifDialogFromBackground) stringResource(R.string.action_cancel)
              else "Cerrar"
            )
          }
          if (notifDialogFromBackground) {
            TextButton(
              onClick = {
                showNotificationDeniedDialog = false
                if (hasCameraPermission) {
                  onToggleBackground(true)
                }
              },
              colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFF5F5F7)),
              modifier = Modifier.testTag("continue_background_without_notif_button"),
            ) {
              Text(stringResource(R.string.action_continue_anyway))
            }
          }
        }
      },
    )
  }

  val toggleBackgroundHandler: (Boolean) -> Unit = { enable ->
    if (!hasCameraPermission) {
      if (enable) {
        pendingBackgroundAfterCameraPerm = true
        cameraLauncher.launch(Manifest.permission.CAMERA)
      }
    } else if (
      enable &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !hasNotificationPermission
    ) {
      notifDialogFromBackground = true
      pendingNotificationFlow = true
      notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      onToggleBackground(enable)
    }
  }

  val needsSetup =
    !hasCameraPermission ||
      !uiState.isAccessibilityEnabled ||
      uiState.handModelState !is HandModelState.Ready

  val startOrAllowAction = {
    if (!hasCameraPermission) {
      pendingBackgroundAfterCameraPerm = false
      cameraLauncher.launch(Manifest.permission.CAMERA)
    } else {
      onStartDetector(activityLifecycleOwner)
    }
  }

  var activeTab by rememberSaveable { mutableStateOf(GestoScreenTab.CAMERA) }
  val isSheetOpen = activeTab != GestoScreenTab.CAMERA
  val isPortraitFeed =
    uiState.telemetry.frameWidth > 0 &&
      uiState.telemetry.frameHeight > 0 &&
      uiState.telemetry.frameHeight > uiState.telemetry.frameWidth

  val latestUiState by rememberUpdatedState(uiState)
  val latestHasCameraPermission by rememberUpdatedState(hasCameraPermission)
  val latestSuppressAutoStart by rememberUpdatedState(suppressAutoStart)
  val movableCameraHud = remember {
    movableContentOf { hudModifier: Modifier ->
      CameraHudView(
        isDetectorActive = latestUiState.isDetectorActive,
        hasCameraPermission = latestHasCameraPermission,
        isBackgroundRunning = latestUiState.isBackgroundRunning,
        isCameraYielded = latestUiState.isCameraYielded,
        telemetry = latestUiState.telemetry,
        cameraError = latestUiState.cameraError,
        modifier = hudModifier,
        allowPreviewAttach = !latestSuppressAutoStart,
        mirrorHorizontal = latestUiState.telemetry.mirrorHorizontal,
        isFrontCamera = latestUiState.telemetry.isFrontCamera,
      )
    }
  }

  val cameraScale by
    animateFloatAsState(
      targetValue = if (isSheetOpen) 0.925f else 1f,
      animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
      label = "cameraScale",
    )
  val cameraAlpha by
    animateFloatAsState(
      targetValue = if (isSheetOpen) 0.34f else 1f,
      animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
      label = "cameraAlpha",
    )
  val cameraTranslationY by
    animateFloatAsState(
      targetValue = if (isSheetOpen) -22f else 0f,
      animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
      label = "cameraTranslationY",
    )

  Column(modifier = modifier.fillMaxSize().background(Color.Black)) {
    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val isCompactHeight = constraints.hasBoundedHeight && maxHeight < 520.dp
      val setupReserve = 82.dp
      val portraitMaxH = (maxHeight - setupReserve).coerceIn(136.dp, 460.dp)
      val landscapeHudMaxH = (maxHeight - 20.dp).coerceAtLeast(130.dp)

      val cameraHudModifier =
        if (isCompactHeight) {
          if (isPortraitFeed) {
            Modifier.heightIn(max = landscapeHudMaxH).aspectRatio(3f / 4f)
          } else {
            Modifier.heightIn(max = landscapeHudMaxH).aspectRatio(16f / 9f)
          }
        } else if (isPortraitFeed) {
          Modifier.heightIn(max = portraitMaxH)
            .widthIn(max = if (isWideLayout) 360.dp else 320.dp)
            .aspectRatio(3f / 4f)
        } else {
          Modifier.heightIn(max = portraitMaxH)
            .widthIn(max = if (isWideLayout) 780.dp else 560.dp)
            .aspectRatio(if (isWideLayout) 16f / 10f else 4f / 3f)
        }

      // LAYER 0: Camera Base Stage (Strictly camera visor + primary controls, zero selectors)
      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer {
              scaleX = cameraScale
              scaleY = cameraScale
              translationY = cameraTranslationY
              alpha = cameraAlpha
            }
            .then(
              if (isSheetOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur(6.dp)
              } else {
                Modifier
              }
            ),
      ) {
        if (isCompactHeight) {
          Row(
            modifier =
              Modifier.fillMaxSize()
                .widthIn(max = 860.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(modifier = Modifier.weight(1.1f), contentAlignment = Alignment.Center) {
              movableCameraHud(cameraHudModifier)
            }
            Column(
              modifier = Modifier.weight(0.9f),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CameraActionButtonsRow(
                uiState = uiState,
                hasCameraPermission = hasCameraPermission,
                onStartOrAllow = startOrAllowAction,
                onStopDetector = { onStopDetector(activityLifecycleOwner) },
                onToggleSoftPause = onToggleSoftPause,
              )
            }
          }
        } else {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .widthIn(max = if (isWideLayout) 820.dp else 560.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              movableCameraHud(cameraHudModifier)
            }

            Column(
              modifier = Modifier.fillMaxWidth().widthIn(max = 540.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CameraActionButtonsRow(
                uiState = uiState,
                hasCameraPermission = hasCameraPermission,
                onStartOrAllow = startOrAllowAction,
                onStopDetector = { onStopDetector(activityLifecycleOwner) },
                onToggleSoftPause = onToggleSoftPause,
              )
            }
          }
        }
      }

      // Dimmed scrim behind overlapping Liquid Glass sheet
      AnimatedVisibility(
        visible = isSheetOpen,
        enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
      ) {
        Box(
          modifier =
            Modifier.fillMaxSize()
              .background(Color.Black.copy(alpha = 0.52f))
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { activeTab = GestoScreenTab.CAMERA },
              )
        )
      }

      // LAYER 1+: Superimposed Spatial Liquid Glass Sheet
      AnimatedVisibility(
        visible = isSheetOpen,
        enter =
          slideInVertically(
            initialOffsetY = { it / 4 },
            animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium),
          ) +
            scaleIn(
              initialScale = 0.94f,
              animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium),
            ) +
            fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
        exit =
          slideOutVertically(
            targetOffsetY = { it / 5 },
            animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
          ) +
            scaleOut(
              targetScale = 0.95f,
              animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
            ) +
            fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
        modifier = Modifier.align(Alignment.BottomCenter),
      ) {
        var dragOffsetY by remember { mutableFloatStateOf(0f) }
        val animatedDragOffset by
          animateFloatAsState(
            targetValue = dragOffsetY,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
            label = "sheetDrag",
          )

        Box(
          contentAlignment = Alignment.BottomCenter,
          modifier =
            Modifier.fillMaxSize()
              .padding(horizontal = 12.dp, vertical = 8.dp)
              .padding(top = if (isCompactHeight) 8.dp else 18.dp),
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
              Modifier.fillMaxWidth()
                .widthIn(max = 820.dp)
                .offset { IntOffset(0, animatedDragOffset.roundToInt().coerceAtLeast(0)) },
          ) {
            // Stacked card rim peek
            Box(
              modifier =
                Modifier.fillMaxWidth(0.9f)
                  .height(10.dp)
                  .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                  .background(
                    Brush.verticalGradient(
                      listOf(Color.White.copy(alpha = 0.09f), Color.White.copy(alpha = 0.02f))
                    )
                  )
                  .border(
                    BorderStroke(
                      1.dp,
                      Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)
                      ),
                    ),
                    RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                  )
            )

            val sheetShape = RoundedCornerShape(28.dp)
            Column(
              modifier =
                Modifier.fillMaxWidth()
                  .clip(sheetShape)
                  .background(
                    Brush.verticalGradient(
                      listOf(
                        Color(0xFF161618).copy(alpha = 0.96f),
                        Color(0xFF0A0A0C).copy(alpha = 0.98f),
                        Color(0xFF040405),
                      )
                    ),
                    sheetShape,
                  )
                  .border(
                    BorderStroke(
                      1.dp,
                      Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.07f))
                      ),
                    ),
                    sheetShape,
                  )
            ) {
              // Drag Handle + Sheet Header
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier =
                  Modifier.fillMaxWidth()
                    .draggable(
                      orientation = Orientation.Vertical,
                      state =
                        rememberDraggableState { delta ->
                          dragOffsetY = (dragOffsetY + delta).coerceAtLeast(0f)
                        },
                      onDragStopped = { velocity ->
                        if (dragOffsetY > 140f || velocity > 900f) {
                          dragOffsetY = 0f
                          activeTab = GestoScreenTab.CAMERA
                        } else {
                          dragOffsetY = 0f
                        }
                      },
                    )
                    .padding(top = 8.dp, bottom = 10.dp, start = 16.dp, end = 16.dp),
              ) {
                Box(
                  modifier =
                    Modifier.width(40.dp)
                      .height(4.dp)
                      .clip(CircleShape)
                      .background(Color.White.copy(alpha = 0.26f))
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                      Modifier.size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                  ) {
                    Icon(
                      imageVector =
                        when (activeTab) {
                          GestoScreenTab.CONTROLS -> Icons.Rounded.Tune
                          GestoScreenTab.GUIDE -> Icons.Rounded.MenuBook
                          GestoScreenTab.AUTH -> Icons.Rounded.VerifiedUser
                          GestoScreenTab.CAMERA -> Icons.Rounded.Videocam
                        },
                      contentDescription = null,
                      tint = Color(0xFFF5F5F7),
                      modifier = Modifier.size(18.dp),
                    )
                  }
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = activeTab.sheetTitle,
                      style = MaterialTheme.typography.titleSmall,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = activeTab.sheetSubtitle,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  LiquidGlassPillButton(
                    onClick = { activeTab = GestoScreenTab.CAMERA },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 36.dp).testTag("close_sheet_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Close,
                      contentDescription = null,
                      modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                      text = "Cerrar",
                      style = MaterialTheme.typography.labelMedium,
                      maxLines = 1,
                    )
                  }
                }
              }

              HorizontalDivider(color = Color.White.copy(alpha = 0.09f))

              // Sheet body with fluid horizontal directional spring transitions
              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
              ) {
                AnimatedContent(
                  targetState = activeTab,
                  transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val slideSpec =
                      spring<IntOffset>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium)
                    val fadeSpec = spring<Float>(stiffness = Spring.StiffnessMedium)
                    val scaleSpec =
                      spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium)
                    val enter =
                      slideInHorizontally(animationSpec = slideSpec) { width ->
                        if (forward) width / 4 else -width / 4
                      } + scaleIn(initialScale = 0.97f, animationSpec = scaleSpec) + fadeIn(fadeSpec)
                    val exit =
                      slideOutHorizontally(animationSpec = slideSpec) { width ->
                        if (forward) -width / 4 else width / 4
                      } + scaleOut(targetScale = 0.97f, animationSpec = scaleSpec) + fadeOut(fadeSpec)
                    enter togetherWith exit
                  },
                  label = "sheetContentTransition",
                ) { tab ->
                  when (tab) {
                    GestoScreenTab.CONTROLS -> {
                      if (isWideLayout || isCompactHeight) {
                        Row(
                          modifier = Modifier.fillMaxWidth(),
                          horizontalArrangement = Arrangement.spacedBy(12.dp),
                          verticalAlignment = Alignment.Top,
                        ) {
                          Box(modifier = Modifier.weight(1.2f)) {
                            WandPointerModeCard(
                              selectedMode = uiState.wandPointerMode,
                              isWandActive = uiState.telemetry.isWandActive,
                              onSelectMode = onChangeWandMode,
                            )
                          }
                          Box(modifier = Modifier.weight(0.8f)) {
                            BackgroundControlCard(
                              uiState = uiState,
                              hasNotificationPermission = hasNotificationPermission,
                              onToggleBackground = toggleBackgroundHandler,
                            )
                          }
                        }
                      } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                          WandPointerModeCard(
                            selectedMode = uiState.wandPointerMode,
                            isWandActive = uiState.telemetry.isWandActive,
                            onSelectMode = onChangeWandMode,
                          )
                          BackgroundControlCard(
                            uiState = uiState,
                            hasNotificationPermission = hasNotificationPermission,
                            onToggleBackground = toggleBackgroundHandler,
                          )
                        }
                      }
                    }

                    GestoScreenTab.GUIDE -> {
                      GuideScreenContent(useTwoColumns = isWideLayout || isCompactHeight)
                    }

                    GestoScreenTab.AUTH -> {
                      AuthorizationScreenContent(
                        hasCameraPermission = hasCameraPermission,
                        hasNotificationPermission = hasNotificationPermission,
                        isAccessibilityEnabled = uiState.isAccessibilityEnabled,
                        isAccessibilityDisconnectedBySystem =
                          !uiState.isAccessibilityEnabled && uiState.isAccessibilitySettingEnabled,
                        handModelState = uiState.handModelState,
                        onRequestCameraPermission = {
                          pendingBackgroundAfterCameraPerm = false
                          cameraLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenAccessibility = { showAccessibilityDialog = true },
                        onRequestNotificationPermission = {
                          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifDialogFromBackground = false
                            pendingNotificationFlow = true
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                          }
                        },
                        onDownloadHandModel = onDownloadHandModel,
                        onCancelDownloadHandModel = onCancelDownloadHandModel,
                      )
                    }

                    GestoScreenTab.CAMERA -> Unit
                  }
                }
              }
            }
          }
        }
      }
    }

    // Floating Apple Liquid Glass Bottom Dock
    FloatingLiquidGlassDock(
      activeTab = activeTab,
      isDetectorActive = uiState.isDetectorActive,
      isWandActive = uiState.telemetry.isWandActive,
      needsSetup = needsSetup,
      onSelectTab = { activeTab = it },
    )
  }
}

@Composable
private fun LiquidGlassCard(
  modifier: Modifier = Modifier,
  borderAccentColor: Color? = null,
  content: @Composable () -> Unit,
) {
  val shape = RoundedCornerShape(22.dp)
  val borderBrush =
    if (borderAccentColor != null) {
      Brush.verticalGradient(
        colors = listOf(borderAccentColor.copy(alpha = 0.52f), borderAccentColor.copy(alpha = 0.22f))
      )
    } else {
      Brush.verticalGradient(
        colors = listOf(Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.06f))
      )
    }
  val fillBrush =
    Brush.verticalGradient(
      colors = listOf(Color.White.copy(alpha = 0.068f), Color.White.copy(alpha = 0.028f))
    )

  Box(
    modifier =
      modifier
        .clip(shape)
        .background(fillBrush, shape)
        .border(BorderStroke(1.dp, borderBrush), shape)
  ) {
    content()
  }
}

@Composable
private fun LiquidPearlButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
  content: @Composable () -> Unit,
) {
  val fillBrush =
    Brush.verticalGradient(
      colors = listOf(Color.White, Color(0xFFEAE7E0))
    )
  Button(
    onClick = onClick,
    enabled = enabled,
    shape = CircleShape,
    contentPadding = PaddingValues(0.dp),
    colors =
      ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = Color(0xFF09090B),
        disabledContainerColor = Color.White.copy(alpha = 0.45f),
        disabledContentColor = Color(0xFF09090B).copy(alpha = 0.65f),
      ),
    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
    modifier =
      modifier
        .clip(CircleShape)
        .background(fillBrush, CircleShape)
        .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.8f)), CircleShape),
  ) {
    Row(
      modifier = Modifier.padding(contentPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      content()
    }
  }
}

@Composable
private fun LiquidGlassPillButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tintColor: Color? = null,
  contentColor: Color = Color(0xFFF5F5F7),
  contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
  content: @Composable () -> Unit,
) {
  val topFill = tintColor?.copy(alpha = 0.24f) ?: Color.White.copy(alpha = 0.14f)
  val bottomFill = tintColor?.copy(alpha = 0.10f) ?: Color.White.copy(alpha = 0.055f)
  val topBorder = tintColor?.copy(alpha = 0.46f) ?: Color.White.copy(alpha = 0.26f)
  val bottomBorder = tintColor?.copy(alpha = 0.22f) ?: Color.White.copy(alpha = 0.08f)

  Button(
    onClick = onClick,
    enabled = enabled,
    shape = CircleShape,
    contentPadding = PaddingValues(0.dp),
    colors =
      ButtonDefaults.buttonColors(
        containerColor = Color.Transparent,
        contentColor = contentColor,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = contentColor.copy(alpha = 0.5f),
      ),
    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
    modifier =
      modifier
        .clip(CircleShape)
        .background(Brush.verticalGradient(listOf(topFill, bottomFill)), CircleShape)
        .border(BorderStroke(1.dp, Brush.verticalGradient(listOf(topBorder, bottomBorder))), CircleShape),
  ) {
    Row(
      modifier = Modifier.padding(contentPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      content()
    }
  }
}

@Composable
private fun AuthorizationScreenContent(
  hasCameraPermission: Boolean,
  hasNotificationPermission: Boolean,
  isAccessibilityEnabled: Boolean,
  isAccessibilityDisconnectedBySystem: Boolean,
  handModelState: HandModelState,
  onRequestCameraPermission: () -> Unit,
  onOpenAccessibility: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onDownloadHandModel: () -> Unit,
  onCancelDownloadHandModel: () -> Unit,
) {
  val gestoColors = LocalGestoColors.current
  val hasModelError = handModelState is HandModelState.Error
  val modelReady = handModelState is HandModelState.Ready

  Column(
    modifier = Modifier.fillMaxWidth().testTag("auth_permissions_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 1. Cámara
    LiquidGlassCard(
      borderAccentColor = if (hasCameraPermission) gestoColors.signalGreen else gestoColors.amberPulse,
      modifier = Modifier.fillMaxWidth().testTag("auth_camera_row"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val accent = if (hasCameraPermission) gestoColors.signalGreen else gestoColors.amberPulse
        Box(
          modifier =
            Modifier.size(36.dp)
              .clip(CircleShape)
              .background(accent.copy(alpha = 0.14f))
              .border(1.dp, accent.copy(alpha = 0.34f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Videocam,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(text = "Cámara", style = MaterialTheme.typography.titleSmall)
          Text(
            text =
              if (hasCameraPermission) "Permiso concedido" else "Necesaria para ver tu mano",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (hasCameraPermission) {
          StatusBadgePill(label = "Permitido", color = gestoColors.signalGreen)
        } else {
          LiquidPearlButton(
            onClick = onRequestCameraPermission,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = 40.dp).testTag("auth_camera_button"),
          ) {
            Text(text = "Permitir", style = MaterialTheme.typography.labelMedium, maxLines = 1)
          }
        }
      }
    }

    // 2. Accesibilidad
    LiquidGlassCard(
      borderAccentColor =
        if (isAccessibilityEnabled) gestoColors.signalGreen else gestoColors.amberPulse,
      modifier = Modifier.fillMaxWidth().testTag("auth_accessibility_row"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val accent =
          if (isAccessibilityEnabled) gestoColors.signalGreen else gestoColors.amberPulse
        Box(
          modifier =
            Modifier.size(36.dp)
              .clip(CircleShape)
              .background(accent.copy(alpha = 0.14f))
              .border(1.dp, accent.copy(alpha = 0.34f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.AccessibilityNew,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              stringResource(
                if (isAccessibilityDisconnectedBySystem) R.string.accessibility_disconnected_title
                else R.string.accessibility_missing_title
              ),
            style = MaterialTheme.typography.titleSmall,
          )
          Text(
            text =
              when {
                isAccessibilityEnabled -> "Activo en otras apps"
                isAccessibilityDisconnectedBySystem ->
                  stringResource(R.string.accessibility_disconnected_desc)
                else -> stringResource(R.string.accessibility_missing_desc)
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (isAccessibilityEnabled) {
          StatusBadgePill(label = "Activo", color = gestoColors.signalGreen)
        } else {
          LiquidGlassPillButton(
            onClick = onOpenAccessibility,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = 40.dp).testTag("setup_accessibility_button"),
          ) {
            Text(
              stringResource(
                if (isAccessibilityDisconnectedBySystem) R.string.action_reconnect
                else R.string.action_activate
              ),
              style = MaterialTheme.typography.labelMedium,
              maxLines = 1,
            )
          }
        }
      }
    }

    // 3. Notificaciones
    LiquidGlassCard(
      borderAccentColor = if (hasNotificationPermission) gestoColors.signalGreen else null,
      modifier = Modifier.fillMaxWidth().testTag("auth_notifications_row"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val accent =
          if (hasNotificationPermission) gestoColors.signalGreen else MaterialTheme.colorScheme.primary
        Box(
          modifier =
            Modifier.size(36.dp)
              .clip(CircleShape)
              .background(accent.copy(alpha = 0.14f))
              .border(1.dp, accent.copy(alpha = 0.3f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.NotificationsActive,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(text = "Notificaciones", style = MaterialTheme.typography.titleSmall)
          Text(
            text =
              if (hasNotificationPermission) "Avisos activos al salir"
              else "Aviso rápido al usar fuera de la app",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (hasNotificationPermission) {
          StatusBadgePill(label = "Permitido", color = gestoColors.signalGreen)
        } else {
          LiquidGlassPillButton(
            onClick = onRequestNotificationPermission,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = 40.dp).testTag("auth_notifications_button"),
          ) {
            Text(text = "Permitir", style = MaterialTheme.typography.labelMedium, maxLines = 1)
          }
        }
      }
    }

    // 4. Modelo de IA
    LiquidGlassCard(
      borderAccentColor =
        when {
          modelReady -> gestoColors.signalGreen
          hasModelError -> MaterialTheme.colorScheme.error
          else -> gestoColors.amberPulse
        },
      modifier = Modifier.fillMaxWidth().testTag("auth_model_row"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val iconAccent =
            when {
              modelReady -> gestoColors.signalGreen
              hasModelError -> MaterialTheme.colorScheme.error
              else -> MaterialTheme.colorScheme.primary
            }
          Box(
            modifier =
              Modifier.size(36.dp)
                .clip(CircleShape)
                .background(iconAccent.copy(alpha = 0.12f))
                .border(1.dp, iconAccent.copy(alpha = 0.28f), CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Rounded.AutoAwesome,
              contentDescription = null,
              tint = iconAccent,
              modifier = Modifier.size(18.dp),
            )
          }
          Spacer(modifier = Modifier.width(10.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.neural_21p_title),
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text =
                when (handModelState) {
                  is HandModelState.Ready -> "Detección de mano lista"
                  is HandModelState.Downloading ->
                    stringResource(
                      R.string.neural_21p_downloading,
                      (handModelState.progress * 100).toInt(),
                    )
                  is HandModelState.Error -> handModelState.message
                  else -> stringResource(R.string.neural_21p_preparing)
                },
              style = MaterialTheme.typography.bodySmall,
              color =
                if (hasModelError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(modifier = Modifier.width(8.dp))
          when {
            modelReady -> StatusBadgePill(label = "Listo", color = gestoColors.signalGreen)
            handModelState is HandModelState.Downloading -> {
              LiquidGlassPillButton(
                onClick = onCancelDownloadHandModel,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 40.dp).testTag("cancel_download_21p_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Close,
                  contentDescription = stringResource(R.string.action_cancel),
                  modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.action_cancel), style = MaterialTheme.typography.labelSmall)
              }
            }
            else -> {
              LiquidPearlButton(
                onClick = onDownloadHandModel,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.heightIn(min = 40.dp).testTag("quick_install_21p_button"),
              ) {
                Text(
                  text =
                    if (hasModelError) stringResource(R.string.action_retry)
                    else stringResource(R.string.action_download),
                  style = MaterialTheme.typography.labelMedium,
                  maxLines = 1,
                )
              }
            }
          }
        }
        if (handModelState is HandModelState.Downloading) {
          LinearProgressIndicator(
            progress = { handModelState.progress.coerceIn(0f, 1f) },
            color = Color(0xFFF5F5F7),
            trackColor = Color.White.copy(alpha = 0.1f),
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
          )
        }
      }
    }
  }
}

@Composable
private fun StatusBadgePill(label: String, color: Color) {
  Box(
    modifier =
      Modifier.clip(CircleShape)
        .background(color.copy(alpha = 0.15f))
        .border(1.dp, color.copy(alpha = 0.35f), CircleShape)
        .padding(horizontal = 12.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = color,
      maxLines = 1,
    )
  }
}

@Composable
private fun CameraActionButtonsRow(
  uiState: MainUiState,
  hasCameraPermission: Boolean,
  onStartOrAllow: () -> Unit,
  onStopDetector: () -> Unit,
  onToggleSoftPause: () -> Unit,
) {
  val gestoColors = LocalGestoColors.current
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (!uiState.isDetectorActive) {
      LiquidPearlButton(
        onClick = onStartOrAllow,
        enabled = !uiState.isCameraTransitioning,
        modifier = Modifier.weight(1f).height(50.dp).testTag("toggle_detector_button"),
      ) {
        Icon(
          imageVector = if (!hasCameraPermission) Icons.Rounded.Videocam else Icons.Rounded.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            when {
              uiState.isCameraTransitioning -> stringResource(R.string.detector_preparing_camera)
              !hasCameraPermission -> stringResource(R.string.detector_allow_camera)
              else -> stringResource(R.string.detector_start)
            },
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
        )
      }
    } else {
      val isPaused = uiState.telemetry.isUserSoftPaused
      LiquidGlassPillButton(
        onClick = onToggleSoftPause,
        tintColor = if (isPaused) gestoColors.amberPulse else null,
        contentColor = if (isPaused) Color(0xFFFFD180) else Color(0xFFF5F5F7),
        modifier = Modifier.weight(1f).height(50.dp).testTag("soft_pause_button"),
      ) {
        Icon(
          imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (isPaused) stringResource(R.string.detector_resume)
            else stringResource(R.string.detector_pause),
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
        )
      }

      LiquidGlassPillButton(
        onClick = onStopDetector,
        enabled = !uiState.isCameraTransitioning,
        tintColor = MaterialTheme.colorScheme.error,
        contentColor = Color(0xFFFFD2CE),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        modifier = Modifier.height(50.dp).testTag("stop_detector_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.PowerSettingsNew,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.detector_stop),
          style = MaterialTheme.typography.labelLarge,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun BackgroundControlCard(
  uiState: MainUiState,
  hasNotificationPermission: Boolean,
  onToggleBackground: (Boolean) -> Unit,
) {
  val gestoColors = LocalGestoColors.current
  LiquidGlassCard(
    borderAccentColor = if (uiState.isBackgroundRunning) gestoColors.signalGreen else null,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 11.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier.size(38.dp)
            .clip(CircleShape)
            .background(
              if (uiState.isBackgroundRunning) gestoColors.signalGreen.copy(alpha = 0.15f)
              else Color.White.copy(alpha = 0.06f)
            )
            .border(
              1.dp,
              if (uiState.isBackgroundRunning) gestoColors.signalGreen.copy(alpha = 0.36f)
              else Color.White.copy(alpha = 0.14f),
              CircleShape,
            ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Layers,
          contentDescription = null,
          tint =
            if (uiState.isBackgroundRunning) gestoColors.signalGreen
            else MaterialTheme.colorScheme.primary,
        )
      }
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stringResource(R.string.bg_control_title),
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text =
            when {
              uiState.isBackgroundRunning && !uiState.isAccessibilityEnabled ->
                stringResource(R.string.bg_control_missing_accessibility_warning)
              uiState.isBackgroundRunning && !hasNotificationPermission ->
                stringResource(R.string.bg_control_active_minimal)
              uiState.isBackgroundRunning -> stringResource(R.string.bg_control_active_minimal)
              uiState.isAccessibilityEnabled -> stringResource(R.string.bg_control_idle)
              else -> stringResource(R.string.bg_control_requires_accessibility)
            },
          style = MaterialTheme.typography.bodySmall,
          color =
            if (
              uiState.isBackgroundRunning &&
                (!uiState.isAccessibilityEnabled || !hasNotificationPermission)
            ) {
              gestoColors.amberPulse
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
      }
      Switch(
        checked = uiState.isBackgroundRunning,
        onCheckedChange = onToggleBackground,
        colors =
          SwitchDefaults.colors(
            checkedThumbColor = Color(0xFF09090B),
            checkedTrackColor = Color(0xFFF5F5F7),
            checkedBorderColor = Color.White.copy(alpha = 0.85f),
            uncheckedThumbColor = Color(0xFFD6D3CB),
            uncheckedTrackColor = Color.White.copy(alpha = 0.1f),
            uncheckedBorderColor = Color.White.copy(alpha = 0.18f),
          ),
        modifier = Modifier.testTag("background_service_switch"),
      )
    }
  }
}

@Composable
private fun WandPointerModeCard(
  selectedMode: WandPointerMode,
  isWandActive: Boolean,
  onSelectMode: (WandPointerMode) -> Unit,
) {
  val gestoColors = LocalGestoColors.current
  LiquidGlassCard(
    borderAccentColor = if (isWandActive) gestoColors.signalGreen else null,
    modifier = Modifier.fillMaxWidth().testTag("wand_pointer_card"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 13.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(34.dp)
              .clip(CircleShape)
              .background(
                if (isWandActive) gestoColors.signalGreen.copy(alpha = 0.16f)
                else Color.White.copy(alpha = 0.06f)
              )
              .border(
                1.dp,
                if (isWandActive) gestoColors.signalGreen.copy(alpha = 0.38f)
                else Color.White.copy(alpha = 0.14f),
                CircleShape,
              ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.TouchApp,
            contentDescription = null,
            tint =
              if (isWandActive) gestoColors.signalGreen
              else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
          text = stringResource(R.string.wand_card_title),
          style = MaterialTheme.typography.titleSmall,
        )
      }

      // Apple Segmented Control Track
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        WandPointerMode.entries.forEach { mode ->
          val isSelected = selectedMode == mode
          val label =
            when (mode) {
              WandPointerMode.AUTO_WAND -> stringResource(R.string.wand_mode_auto_short)
              WandPointerMode.ALWAYS_ON -> stringResource(R.string.wand_mode_fixed_short)
              WandPointerMode.OFF -> stringResource(R.string.wand_mode_off_short)
            }
          val pillShape = RoundedCornerShape(12.dp)
          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 40.dp)
                .clip(pillShape)
                .then(
                  if (isSelected) {
                    Modifier.background(
                        Brush.verticalGradient(
                          listOf(Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.09f))
                        ),
                        pillShape,
                      )
                      .border(1.dp, Color.White.copy(alpha = 0.28f), pillShape)
                  } else {
                    Modifier
                  }
                )
                .clickable { onSelectMode(mode) }
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .testTag("wand_mode_${mode.name.lowercase()}"),
          ) {
            Text(
              text = label,
              style = MaterialTheme.typography.labelMedium,
              color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      Text(
        text = selectedMode.description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun FloatingLiquidGlassDock(
  activeTab: GestoScreenTab,
  isDetectorActive: Boolean,
  isWandActive: Boolean,
  needsSetup: Boolean,
  onSelectTab: (GestoScreenTab) -> Unit,
) {
  val tabs = GestoScreenTab.entries
  val gestoColors = LocalGestoColors.current
  val density = LocalDensity.current
  val tabBounds = remember { mutableStateMapOf<GestoScreenTab, Pair<Dp, Dp>>() }
  val activeBounds = tabBounds[activeTab]

  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
  ) {
    BoxWithConstraints(
      modifier =
        Modifier.widthIn(max = 430.dp)
          .fillMaxWidth()
          .clip(CircleShape)
          .background(
            Brush.verticalGradient(
              listOf(
                Color(0xFF1C1C1E).copy(alpha = 0.88f),
                Color(0xFF0C0C0E).copy(alpha = 0.94f),
              )
            ),
            CircleShape,
          )
          .border(
            BorderStroke(
              1.dp,
              Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.08f))
              ),
            ),
            CircleShape,
          )
          .padding(4.dp)
          .testTag("floating_screen_dock")
    ) {
      val compactLabels = maxWidth < 380.dp
      val pillOffset by
        animateDpAsState(
          targetValue = activeBounds?.first ?: 0.dp,
          animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
          label = "dockPillOffset",
        )
      val pillWidth by
        animateDpAsState(
          targetValue = activeBounds?.second ?: 0.dp,
          animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
          label = "dockPillWidth",
        )

      if (pillWidth > 0.dp) {
        Box(
          modifier =
            Modifier.offset(x = pillOffset)
              .width(pillWidth)
              .height(40.dp)
              .clip(CircleShape)
              .background(
                Brush.verticalGradient(listOf(Color.White, Color(0xFFEAE7E0))),
                CircleShape,
              )
              .border(1.dp, Color.White.copy(alpha = 0.9f), CircleShape)
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        tabs.forEach { tab ->
          val isSelected = tab == activeTab
          val icon: ImageVector =
            when (tab) {
              GestoScreenTab.CAMERA -> Icons.Rounded.Videocam
              GestoScreenTab.CONTROLS -> Icons.Rounded.Tune
              GestoScreenTab.GUIDE -> Icons.Rounded.MenuBook
              GestoScreenTab.AUTH -> Icons.Rounded.VerifiedUser
            }
          val dotColor: Color? =
            when {
              tab == GestoScreenTab.CAMERA && isDetectorActive && !isSelected ->
                gestoColors.signalGreen
              tab == GestoScreenTab.CONTROLS && isDetectorActive && isWandActive && !isSelected ->
                gestoColors.signalGreen
              tab == GestoScreenTab.AUTH && needsSetup && !isSelected -> gestoColors.amberPulse
              else -> null
            }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier =
              Modifier.height(40.dp)
                .onGloballyPositioned { coords ->
                  val xDp = with(density) { coords.positionInParent().x.toDp() }
                  val wDp = with(density) { coords.size.width.toDp() }
                  if (wDp > 0.dp) {
                    tabBounds[tab] = xDp to wDp
                  }
                }
                .clip(CircleShape)
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null,
                  onClick = { onSelectTab(tab) },
                )
                .padding(horizontal = if (compactLabels) 7.dp else 10.dp)
                .testTag(tab.testTag),
          ) {
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = if (isSelected) Color(0xFF09090B) else Color(0xFFD6D3CB),
              modifier = Modifier.size(if (compactLabels) 14.dp else 16.dp),
            )
            Spacer(modifier = Modifier.width(if (compactLabels) 3.dp else 5.dp))
            Text(
              text = tab.label,
              style = MaterialTheme.typography.labelMedium.copy(
                fontSize = if (compactLabels) 11.sp else 12.sp
              ),
              fontWeight = FontWeight.SemiBold,
              color = if (isSelected) Color(0xFF09090B) else Color(0xFFE8E6E0),
              maxLines = 1,
              softWrap = false,
            )
            if (dotColor != null) {
              Spacer(modifier = Modifier.width(4.dp))
              Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun GuideScreenContent(useTwoColumns: Boolean = false) {
  val gestures = GestureType.MINIMALIST_ACTIVE
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // 1. Gestos rápidos
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.gesture_guide_title),
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = stringResource(R.string.gesture_guide_subtitle),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("gesture_guide_card"),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (useTwoColumns) {
            val rows = gestures.chunked(2)
            rows.forEach { pair ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                pair.forEach { gesture ->
                  Box(modifier = Modifier.weight(1f)) {
                    GestureReferenceRow(gesture = gesture)
                  }
                }
                if (pair.size == 1) {
                  Spacer(modifier = Modifier.weight(1f))
                }
              }
            }
          } else {
            gestures.forEachIndexed { index, gesture ->
              GestureReferenceRow(gesture = gesture)
              if (index < gestures.lastIndex) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
              }
            }
          }
        }
      }
    }

    // 2. Puntero con el índice
    Column(
      modifier = Modifier.fillMaxWidth().testTag("wand_guide_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = "Puntero con el índice", style = MaterialTheme.typography.titleSmall)
        Text(
          text = "En Automático o Solo puntero",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        WandMicroHintCard(
          title = "1 dedo",
          detail = "Mueve el puntero",
          modifier = Modifier.weight(1f),
        )
        WandMicroHintCard(
          title = "2 dedos",
          detail = "Clic rápido",
          modifier = Modifier.weight(1f),
        )
        WandMicroHintCard(
          title = "+ Pulgar (3)",
          detail = "Arrastre y scroll",
          modifier = Modifier.weight(1f),
        )
      }
    }

    // 3. Modos
    Column(
      modifier = Modifier.fillMaxWidth().testTag("modes_guide_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(text = "Modos", style = MaterialTheme.typography.titleSmall)
      LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ModeGuideRow(
            title = "Automático",
            detail =
              "Usa los 5 gestos; apunta con el índice para abrir el puntero y vuelve tras 1 s sin apuntar o al abrir la palma.",
          )
          HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
          ModeGuideRow(
            title = "Solo puntero",
            detail = "Mantiene el puntero activo siempre que vea tu mano y pausa los 5 gestos.",
          )
          HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
          ModeGuideRow(
            title = "Solo gestos",
            detail = "Usa únicamente los 5 gestos rápidos sin mostrar puntero.",
          )
          HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
          ModeGuideRow(
            title = "Usar fuera de la app",
            detail = "Mantiene el detector activo al abrir otras apps.",
          )
        }
      }
    }
  }
}

@Composable
private fun WandMicroHintCard(
  title: String,
  detail: String,
  modifier: Modifier = Modifier,
) {
  LiquidGlassCard(modifier = modifier) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
      Text(text = title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = detail,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ModeGuideRow(title: String, detail: String) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(text = title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    Text(
      text = detail,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun GestureReferenceRow(gesture: GestureType) {
  val action = GesturePreferencesRepository.defaultActionFor(gesture)
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(vertical = 3.dp)
        .testTag("gesture_guide_row_${gesture.name.lowercase()}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Surface(
      color = Color.White.copy(alpha = 0.06f),
      shape = CircleShape,
      border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
      modifier = Modifier.size(36.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          imageVector = gesture.icon(),
          contentDescription = null,
          tint = Color(0xFFE8E6E0),
          modifier = Modifier.size(18.dp),
        )
      }
    }
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = action.displayName,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = gesture.description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
