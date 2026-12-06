import { useCallback, useEffect, useRef, useState } from 'react';
import {
  dispatchWebWandClickAt,
  dispatchWebWandDragPhase,
  executeBrowserAndBridgeEffects,
  tryEnterPictureInPicture,
  tryExitPictureInPicture,
} from './control/webActionExecutor';
import {
  readStoredAccessibilityEnabled,
  readStoredWandMode,
  writeStoredAccessibilityEnabled,
  writeStoredWandMode,
} from './data/webPreferences';
import {
  createInitialTelemetry,
  DetectionSource,
  type DetectorTelemetry,
  defaultActionFor,
  DeviceAction,
  GestureType,
  type HandModelState,
  type MainUiState,
  minimalistDefaults,
  PipelineStage,
  WandPointerMode,
} from './model/gestureModels';
import { DetectorScreen } from './screens/DetectorScreen';
import { WandCursorOverlay, wandCursorBus } from './components/WandCursorOverlay';
import { HAND_CONNECTIONS } from './vision/handClassifier';
import { HandInteractionProcessor } from './vision/handInteractionProcessor';
import { evaluateVideoFrameProcessing } from './vision/videoFrameGuard';
import { resolveMirrorForFacingMode, WebHandLandmarkerEngine } from './vision/webHandLandmarker';

export default function App() {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const landmarkerRef = useRef<WebHandLandmarkerEngine | null>(null);
  const processorRef = useRef<HandInteractionProcessor | null>(null);
  const rafRef = useRef<number | null>(null);
  const rvfcHandleRef = useRef<{ video: HTMLVideoElement; id: number } | null>(null);
  const rvfcWatchdogTimerRef = useRef<number | null>(null);
  const wakeLockRef = useRef<WakeLockSentinel | null>(null);
  const activeNotificationRef = useRef<Notification | null>(null);
  const autoDownloadAttemptedRef = useRef(false);
  const settingsRef = useRef(minimalistDefaults());
  const isActiveRef = useRef(false);
  const lastUiTelemetryAtRef = useRef(0);
  const lastTelemetryRef = useRef<DetectorTelemetry | null>(null);
  const lastProcessedVideoTimeRef = useRef(-1);
  const lastTimeAdvancedAtRef = useRef(0);
  const lastAnalysisPerfMsRef = useRef(0);
  const isMountedRef = useRef(true);
  const isStartingCameraRef = useRef(false);
  const cameraStartGenRef = useRef(0);

  const [hasCameraPermission, setHasCameraPermission] = useState(false);
  const [cameraPermissionState, setCameraPermissionState] = useState<
    'granted' | 'denied' | 'prompt'
  >('prompt');
  const [hasNotificationPermission, setHasNotificationPermission] = useState<boolean>(() =>
    typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );

  const [uiState, setUiState] = useState<MainUiState>(() => {
    const initialWandMode = readStoredWandMode();
    settingsRef.current.wandPointerMode = initialWandMode;
    const accEnabled = readStoredAccessibilityEnabled();
    const telemetry = createInitialTelemetry();
    telemetry.wandMode = initialWandMode;
    return {
      telemetry,
      isDetectorActive: false,
      isBackgroundRunning: false,
      isCameraYielded: false,
      isCameraTransitioning: false,
      userStoppedDetector: false,
      isAccessibilityEnabled: accEnabled,
      wandPointerMode: initialWandMode,
      cameraError: null,
      handModelState: { status: 'not_installed' },
      isStateHydrated: true,
    };
  });

  const initializeEngineWithErrorSync = useCallback(
    async (engine: WebHandLandmarkerEngine, isCancelled?: () => boolean): Promise<boolean> => {
      const ok = await engine.ensureDetectorInitialized();
      if (!ok && !isCancelled?.()) {
        const message =
          engine.getLastErrorMessage() ?? 'No se pudo iniciar la IA de gestos en este navegador.';
        setUiState((prev) => ({
          ...prev,
          handModelState: { status: 'error', message },
        }));
      }
      return ok;
    },
    [],
  );

  const executeControlAction = useCallback(
    (action: DeviceAction, gesture: GestureType | null = null) => {
      if (action === DeviceAction.NONE) return;
      executeBrowserAndBridgeEffects({
        action,
        gesture,
        hapticFeedback: settingsRef.current.hapticFeedback,
      });
    },
    [],
  );

  // Sync live browser camera & notification permission state when supported
  useEffect(() => {
    if (typeof navigator === 'undefined' || !navigator.permissions?.query) return;
    let active = true;
    const cleanups: Array<() => void> = [];

    navigator.permissions
      .query({ name: 'camera' as PermissionName })
      .then((status) => {
        if (!active) return;
        const apply = () => {
          const s = status.state === 'granted' || status.state === 'denied' ? status.state : 'prompt';
          setCameraPermissionState(s);
          setHasCameraPermission(s === 'granted');
        };
        apply();
        status.onchange = apply;
        cleanups.push(() => {
          status.onchange = null;
        });
      })
      .catch(() => {});

    navigator.permissions
      .query({ name: 'notifications' as PermissionName })
      .then((status) => {
        if (!active) return;
        const apply = () => {
          setHasNotificationPermission(status.state === 'granted');
        };
        apply();
        status.onchange = apply;
        cleanups.push(() => {
          status.onchange = null;
        });
      })
      .catch(() => {});

    return () => {
      active = false;
      cleanups.forEach((fn) => fn());
    };
  }, []);

  // Expose high-level state on <body> for browser inspection
  useEffect(() => {
    const state = uiState.isDetectorActive
      ? uiState.telemetry.isUserSoftPaused
        ? 'paused'
        : 'active'
      : 'idle';
    document.body.setAttribute('data-state', state);
  }, [uiState.isDetectorActive, uiState.telemetry.isUserSoftPaused]);

  const handleDownloadHandModel = useCallback(async () => {
    const engine = landmarkerRef.current;
    if (!engine) return;
    const result: HandModelState = await engine.downloadOfficialModel((progressState) => {
      setUiState((prev) => ({ ...prev, handModelState: progressState }));
    });
    setUiState((prev) => ({ ...prev, handModelState: result }));
    if (result.status === 'ready') {
      await initializeEngineWithErrorSync(engine);
    }
  }, [initializeEngineWithErrorSync]);

  const handleCancelDownloadHandModel = useCallback(() => {
    landmarkerRef.current?.cancelDownload();
    setUiState((prev) => ({
      ...prev,
      handModelState: { status: 'not_installed' },
    }));
  }, []);

  // Initialize MediaPipe engine, check cached model, and auto-download if missing
  useEffect(() => {
    isMountedRef.current = true;
    const engine = new WebHandLandmarkerEngine();
    landmarkerRef.current = engine;

    const processor = new HandInteractionProcessor({
      actionForGestureProvider: defaultActionFor,
      onGestureDetected: (detection) => {
        const action = defaultActionFor(detection.gesture);
        if (action === DeviceAction.NONE) return;
        executeControlAction(action, detection.gesture);
      },
      onWandClick: (point) => {
        dispatchWebWandClickAt(point.x, point.y, settingsRef.current.hapticFeedback);
      },
      onWandDrag: (event) => {
        dispatchWebWandDragPhase(
          event.phase,
          event.position.x,
          event.position.y,
          settingsRef.current.hapticFeedback,
        );
      },
    });
    processor.updateWandMode(settingsRef.current.wandPointerMode);
    if (typeof window !== 'undefined') {
      processor.updateViewportMetrics(window.innerWidth, window.innerHeight);
    }
    processorRef.current = processor;

    let cancelled = false;
    engine.checkCachedModel().then((state) => {
      if (cancelled) return;
      setUiState((prev) => ({ ...prev, handModelState: state }));
      if (state.status === 'ready') {
        void initializeEngineWithErrorSync(engine, () => cancelled);
      } else if (!autoDownloadAttemptedRef.current) {
        autoDownloadAttemptedRef.current = true;
        void engine.downloadOfficialModel((progressState) => {
          if (!cancelled) {
            setUiState((prev) => ({ ...prev, handModelState: progressState }));
          }
        }).then((downloaded) => {
          if (!cancelled) {
            setUiState((prev) => ({ ...prev, handModelState: downloaded }));
            if (downloaded.status === 'ready') {
              void initializeEngineWithErrorSync(engine, () => cancelled);
            }
          }
        });
      }
    });

    if (typeof navigator !== 'undefined' && navigator.permissions?.query) {
      navigator.permissions
        .query({ name: 'camera' as PermissionName })
        .then((perm) => {
          if (!cancelled && perm.state === 'granted') {
            setHasCameraPermission(true);
          }
        })
        .catch(() => {});
    }

    const onVisibility = () => {
      if (typeof Notification !== 'undefined') {
        setHasNotificationPermission(Notification.permission === 'granted');
      }
      if (!document.hidden && isActiveRef.current && videoRef.current && streamRef.current) {
        void videoRef.current.play().catch(() => {});
      }
    };
    const onResizeOrRotate = () => {
      processor.updateViewportMetrics(window.innerWidth, window.innerHeight);
      const vid = videoRef.current;
      if (vid && vid.videoWidth > 0 && vid.videoHeight > 0) {
        processor.updateFrameMetrics(vid.videoWidth, vid.videoHeight, false);
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    window.addEventListener('resize', onResizeOrRotate);
    window.screen?.orientation?.addEventListener?.('change', onResizeOrRotate);

    return () => {
      cancelled = true;
      isMountedRef.current = false;
      cameraStartGenRef.current += 1;
      isStartingCameraRef.current = false;
      isActiveRef.current = false;
      document.removeEventListener('visibilitychange', onVisibility);
      window.removeEventListener('resize', onResizeOrRotate);
      window.screen?.orientation?.removeEventListener?.('change', onResizeOrRotate);
      if (rafRef.current !== null) {
        cancelAnimationFrame(rafRef.current);
        rafRef.current = null;
      }
      if (rvfcWatchdogTimerRef.current !== null) {
        window.clearTimeout(rvfcWatchdogTimerRef.current);
        rvfcWatchdogTimerRef.current = null;
      }
      if (rvfcHandleRef.current) {
        const { video, id } = rvfcHandleRef.current;
        const vAny = video as HTMLVideoElement & {
          cancelVideoFrameCallback?: (handle: number) => void;
        };
        vAny.cancelVideoFrameCallback?.(id);
        rvfcHandleRef.current = null;
      }
      processor.resetTransientTrackingOnStop(performance.now());
      wandCursorBus.publish({
        visible: false,
        x: 0.5,
        y: 0.5,
        isClickLocked: false,
        isDragging: false,
        actionProgress: 0,
        lastClickTimestamp: 0,
        frameTimeMs: performance.now(),
      });
      if (streamRef.current) {
        streamRef.current.getTracks().forEach((t) => t.stop());
        streamRef.current = null;
      }
      void wakeLockRef.current?.release().catch(() => {});
      wakeLockRef.current = null;
      activeNotificationRef.current?.close();
      activeNotificationRef.current = null;
      engine.close();
    };
  }, [executeControlAction, initializeEngineWithErrorSync]);

  const videoListenersCleanupRef = useRef<(() => void) | null>(null);

  const syncStreamToVideoElement = useCallback(
    (video: HTMLVideoElement | null, stream: MediaStream | null, active: boolean) => {
      videoListenersCleanupRef.current?.();
      videoListenersCleanupRef.current = null;
      if (!active || !video || !stream) return;
      if (video.srcObject !== stream) {
        video.srcObject = stream;
      }
      const syncVideoMetrics = () => {
        if (video.videoWidth > 0 && video.videoHeight > 0) {
          processorRef.current?.updateFrameMetrics(video.videoWidth, video.videoHeight, false);
        }
        processorRef.current?.updateViewportMetrics(window.innerWidth, window.innerHeight);
      };
      video.addEventListener('loadedmetadata', syncVideoMetrics);
      video.addEventListener('resize', syncVideoMetrics);
      syncVideoMetrics();
      void video.play().catch(() => {});
      videoListenersCleanupRef.current = () => {
        video.removeEventListener('loadedmetadata', syncVideoMetrics);
        video.removeEventListener('resize', syncVideoMetrics);
      };
    },
    [],
  );

  const attachVideoElement = useCallback(
    (el: HTMLVideoElement | null) => {
      const prev = videoRef.current;
      videoRef.current = el;
      if (el && el !== prev) {
        syncStreamToVideoElement(
          el,
          streamRef.current,
          isActiveRef.current && !uiState.cameraError,
        );
      } else if (!el) {
        videoListenersCleanupRef.current?.();
        videoListenersCleanupRef.current = null;
      }
    },
    [syncStreamToVideoElement, uiState.cameraError],
  );

  // Reactively attach MediaStream whenever <video> mounts or active state changes
  useEffect(() => {
    syncStreamToVideoElement(
      videoRef.current,
      streamRef.current,
      uiState.isDetectorActive && !uiState.cameraError,
    );
    return () => {
      videoListenersCleanupRef.current?.();
      videoListenersCleanupRef.current = null;
    };
  }, [
    syncStreamToVideoElement,
    uiState.isDetectorActive,
    uiState.cameraError,
    uiState.isCameraYielded,
  ]);

  // Screen wake lock while detector is actively tracking
  useEffect(() => {
    const shouldHoldWakeLock = uiState.isDetectorActive && !uiState.telemetry.isUserSoftPaused;
    let effectCancelled = false;

    if (
      shouldHoldWakeLock &&
      'wakeLock' in navigator &&
      (!wakeLockRef.current || wakeLockRef.current.released)
    ) {
      wakeLockRef.current = null;
      void navigator.wakeLock
        .request('screen')
        .then((sentinel) => {
          if (effectCancelled || !isActiveRef.current) {
            void sentinel.release().catch(() => {});
            return;
          }
          wakeLockRef.current = sentinel;
          sentinel.addEventListener(
            'release',
            () => {
              if (wakeLockRef.current === sentinel) {
                wakeLockRef.current = null;
              }
            },
            { once: true },
          );
        })
        .catch(() => {});
    } else if (!shouldHoldWakeLock && wakeLockRef.current) {
      const prevLock = wakeLockRef.current;
      wakeLockRef.current = null;
      void prevLock.release().catch(() => {});
    }

    return () => {
      effectCancelled = true;
    };
  }, [uiState.isDetectorActive, uiState.telemetry.isUserSoftPaused]);

  const stopCameraStream = useCallback(() => {
    cameraStartGenRef.current += 1;
    isStartingCameraRef.current = false;
    isActiveRef.current = false;
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    if (rvfcWatchdogTimerRef.current !== null) {
      window.clearTimeout(rvfcWatchdogTimerRef.current);
      rvfcWatchdogTimerRef.current = null;
    }
    if (rvfcHandleRef.current) {
      const { video, id } = rvfcHandleRef.current;
      const vAny = video as HTMLVideoElement & {
        cancelVideoFrameCallback?: (handle: number) => void;
      };
      vAny.cancelVideoFrameCallback?.(id);
      rvfcHandleRef.current = null;
    }
    lastAnalysisPerfMsRef.current = 0;
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((track) => track.stop());
      streamRef.current = null;
    }
    if (videoRef.current) {
      videoRef.current.srcObject = null;
    }
    activeNotificationRef.current?.close();
    activeNotificationRef.current = null;
    void tryExitPictureInPicture();
    processorRef.current?.resetTransientTrackingOnStop(performance.now());
    landmarkerRef.current?.resetTransientStates();
    wandCursorBus.publish({
      visible: false,
      x: 0.5,
      y: 0.5,
      isClickLocked: false,
      isDragging: false,
      actionProgress: 0,
      lastClickTimestamp: 0,
      frameTimeMs: performance.now(),
    });
    lastTelemetryRef.current = null;
    lastProcessedVideoTimeRef.current = -1;
    lastTimeAdvancedAtRef.current = 0;
    setUiState((prev) => {
      const nextTelemetry = createInitialTelemetry();
      nextTelemetry.wandMode = settingsRef.current.wandPointerMode;
      return {
        ...prev,
        isDetectorActive: false,
        isBackgroundRunning: false,
        isCameraTransitioning: false,
        userStoppedDetector: true,
        telemetry: nextTelemetry,
      };
    });
  }, []);

  const runAnalysisLoop = useCallback(() => {
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    if (rvfcWatchdogTimerRef.current !== null) {
      window.clearTimeout(rvfcWatchdogTimerRef.current);
      rvfcWatchdogTimerRef.current = null;
    }
    if (rvfcHandleRef.current) {
      const { video, id } = rvfcHandleRef.current;
      const vAny = video as HTMLVideoElement & {
        cancelVideoFrameCallback?: (handle: number) => void;
      };
      vAny.cancelVideoFrameCallback?.(id);
      rvfcHandleRef.current = null;
    }

    const processFrameAt = (rawNowMs: number, fromVideoFrameCallback: boolean) => {
      if (!isActiveRef.current) return;
      const nowMs = Math.max(lastAnalysisPerfMsRef.current + 1, rawNowMs);
      const processor = processorRef.current;
      const engine = landmarkerRef.current;
      const video = videoRef.current;
      const settings = settingsRef.current;

      if (processor && engine && video) {
        const wandEnabled = settings.wandPointerMode !== WandPointerMode.OFF;
        const targetInterval = processor.isUserSoftPaused
          ? 260
          : fromVideoFrameCallback && (wandEnabled || processor.isWandTrackingSoon())
            ? 0
            : wandEnabled || processor.isWandTrackingSoon()
              ? 6
              : settings.intervalMs;

        if (nowMs - processor.lastAnalyzedTimeMs() >= targetInterval) {
          const ready = engine.isReady();
          const trackLive =
            streamRef.current?.getVideoTracks().some((t) => t.readyState === 'live') ?? false;
          const decision = evaluateVideoFrameProcessing({
            readyState: video.readyState,
            videoWidth: video.videoWidth,
            videoHeight: video.videoHeight,
            trackLive,
            currentTime: video.currentTime,
            lastProcessedVideoTime: lastProcessedVideoTimeRef.current,
            lastTimeAdvancedAtMs: lastTimeAdvancedAtRef.current,
            nowMs,
          });

          const shouldCommit =
            processor.isUserSoftPaused ||
            !ready ||
            decision.status !== 'duplicate_skip' ||
            fromVideoFrameCallback;

          if (shouldCommit) {
            lastAnalysisPerfMsRef.current = nowMs;
            processor.updateViewportMetrics(window.innerWidth, window.innerHeight);
            if (video.videoWidth > 0 && video.videoHeight > 0) {
              processor.updateFrameMetrics(video.videoWidth, video.videoHeight, false);
            }
            processor.setMediaPipeActive(ready);
            processor.recordCommittedFrame(nowMs);

            if (!processor.isUserSoftPaused && ready) {
              lastProcessedVideoTimeRef.current = decision.nextProcessedVideoTime;
              lastTimeAdvancedAtRef.current = decision.nextTimeAdvancedAtMs;

              if (decision.status === 'new_frame' || (fromVideoFrameCallback && trackLive && video.readyState >= 2 && video.videoWidth > 0)) {
                const enableAirPush = defaultActionFor(GestureType.AIR_PUSH) !== DeviceAction.NONE;
                const output = engine.detectVideoFrame(
                  video,
                  nowMs,
                  settings.mirrorHorizontal,
                  enableAirPush,
                );
                if (output) {
                  const { analysis, pointerSpeed } = output;
                  processor.updatePredictedRoi(analysis.bounds);
                  processor.updateMediaPipeTelemetry({
                    points21: analysis.points21,
                    handSide: output.primaryHandSide,
                    connections: HAND_CONNECTIONS,
                    staticPoseLabel: analysis.staticPoseLabel,
                    fingerCount: analysis.fingerCount,
                    wristAngleDeg: analysis.wristAngleDeg,
                    avgZ: analysis.avgZ,
                    pinchRatio: analysis.pinchRatio,
                    pinchDistanceCm: analysis.pinchDistanceCm,
                    speed: pointerSpeed,
                  });
                  processor.processHandFrame(
                    {
                      source: DetectionSource.MEDIAPIPE_21,
                      smoothX: analysis.palmCenter.x,
                      smoothY: analysis.palmCenter.y,
                      avgZ: analysis.avgZ,
                      palmSpan: analysis.palmSpan,
                      wristAngleDeg: analysis.wristAngleDeg,
                      wristAngleRad: analysis.wristAngleRad,
                      fingerCount: analysis.fingerCount,
                      pinchRatio: analysis.pinchRatio,
                      isPinched: analysis.isPinched || analysis.pinchRatio < 0.34,
                      isOpenPinch: !analysis.isPinched && analysis.pinchRatio > 0.46,
                      pinchDistanceCm: analysis.pinchDistanceCm,
                      hasPinchDistance: true,
                      enforcePalmHoldFingerGate: true,
                      staticPose: analysis.staticPose,
                      airPushDetected: output.airPushDetected,
                      pinchConfidence: analysis.pinchDistanceCm !== null ? 0.96 : 0.94,
                      speed: pointerSpeed,
                      indexTipX: analysis.primaryIndexTip.x,
                      indexTipY: analysis.primaryIndexTip.y,
                      indexMcpX: analysis.indexMcp.x,
                      indexMcpY: analysis.indexMcp.y,
                      middleMcpX: analysis.middleMcp.x,
                      middleMcpY: analysis.middleMcp.y,
                      rawIndexTipX: analysis.rawIndexTip?.x,
                      rawIndexTipY: analysis.rawIndexTip?.y,
                      rawIndexMcpX: analysis.rawIndexMcp?.x,
                      rawIndexMcpY: analysis.rawIndexMcp?.y,
                      rawMiddleMcpX: analysis.rawMiddleMcp?.x,
                      rawMiddleMcpY: analysis.rawMiddleMcp?.y,
                      indexStraightnessCos: analysis.indexStraightnessCos,
                      indexReachRatio: analysis.indexReachRatio,
                      isOnlyIndexExtended: analysis.isOnlyIndexExtended,
                      isThumbExtended: analysis.isThumbExtended,
                      isTwoFingerWand: analysis.isTwoFingerWand,
                      isTwoFingerSympathetic: analysis.isTwoFingerSympathetic,
                      twoFingerSpreadCos: analysis.twoFingerSpreadCos,
                      twoFingerSpreadRatio: analysis.twoFingerSpreadRatio,
                      isTwoFingersTogether: analysis.isTwoFingersTogether,
                      twoFingerCenterX: analysis.twoFingerCenter.x,
                      twoFingerCenterY: analysis.twoFingerCenter.y,
                      isOpenPalmNeutral: analysis.isOpenPalmNeutral,
                    },
                    settings,
                    nowMs,
                  );
                } else {
                  processor.onMediaPipeTransientMiss();
                  processor.resetHandTrackingOutputs(nowMs, settings.wandPointerMode);
                }
              } else {
                processor.onMediaPipeTransientMiss();
                processor.resetHandTrackingOutputs(nowMs, settings.wandPointerMode);
              }
            } else if (!processor.isUserSoftPaused) {
              lastProcessedVideoTimeRef.current = -1;
              lastTimeAdvancedAtRef.current = 0;
              processor.onMediaPipeTransientMiss();
              processor.resetHandTrackingOutputs(nowMs, settings.wandPointerMode);
            }

            const snapshot = processor.buildTelemetrySnapshot();

            // Push fresh cursor target directly to WandCursorOverlay compositor bus (0ms latency, zero React commit)
            wandCursorBus.publish({
              visible:
                !snapshot.isUserSoftPaused && snapshot.isWandActive && snapshot.pointerPosition !== null,
              x: snapshot.pointerPosition?.x ?? 0.5,
              y: snapshot.pointerPosition?.y ?? 0.5,
              isClickLocked: snapshot.isWandClickLocked,
              isDragging: snapshot.isWandDragging,
              actionProgress: snapshot.wandActionProgress,
              lastClickTimestamp: snapshot.lastWandClickTimestamp,
              frameTimeMs: nowMs,
            });

            // Keep React commits strictly for HUD state edges or calm 180ms cadence when cursor glides
            const prevSnap = lastTelemetryRef.current;
            const discreteChanged =
              !prevSnap ||
              prevSnap.isWandActive !== snapshot.isWandActive ||
              prevSnap.isWandClickLocked !== snapshot.isWandClickLocked ||
              prevSnap.isWandDragging !== snapshot.isWandDragging ||
              prevSnap.isUserSoftPaused !== snapshot.isUserSoftPaused ||
              prevSnap.lastWandClickTimestamp !== snapshot.lastWandClickTimestamp ||
              prevSnap.lastDetectionTimestamp !== snapshot.lastDetectionTimestamp ||
              prevSnap.handsDetectedCount !== snapshot.handsDetectedCount ||
              prevSnap.activeStaticHandPose !== snapshot.activeStaticHandPose ||
              prevSnap.pipelineStage !== snapshot.pipelineStage ||
              prevSnap.frameWidth !== snapshot.frameWidth ||
              prevSnap.frameHeight !== snapshot.frameHeight ||
              prevSnap.isMediaPipeActive !== snapshot.isMediaPipeActive;

            const uiCommitIntervalMs = snapshot.isWandActive ? 180 : 85;
            if (discreteChanged || nowMs - lastUiTelemetryAtRef.current >= uiCommitIntervalMs) {
              lastUiTelemetryAtRef.current = nowMs;
              lastTelemetryRef.current = snapshot;
              setUiState((prev) => ({ ...prev, telemetry: snapshot }));
            }
          }
        }
      }
    };

    type VideoWithRvfc = HTMLVideoElement & {
      requestVideoFrameCallback?: (cb: (now: number, meta: { mediaTime: number }) => void) => number;
      cancelVideoFrameCallback?: (id: number) => void;
    };

    const scheduleVideoOrRaf = () => {
      if (!isActiveRef.current) return;
      if (rvfcWatchdogTimerRef.current !== null) {
        window.clearTimeout(rvfcWatchdogTimerRef.current);
        rvfcWatchdogTimerRef.current = null;
      }
      const vid = videoRef.current as VideoWithRvfc | null;
      if (vid && typeof vid.requestVideoFrameCallback === 'function' && vid.readyState >= 2) {
        const id = vid.requestVideoFrameCallback((now) => {
          if (rvfcWatchdogTimerRef.current !== null) {
            window.clearTimeout(rvfcWatchdogTimerRef.current);
            rvfcWatchdogTimerRef.current = null;
          }
          rvfcHandleRef.current = null;
          processFrameAt(now, true);
          scheduleVideoOrRaf();
        });
        rvfcHandleRef.current = { video: vid, id };
        // Watchdog ensures frozen hardware streams still run stall-recovery & drag end cleanup
        rvfcWatchdogTimerRef.current = window.setTimeout(() => {
          rvfcWatchdogTimerRef.current = null;
          if (!isActiveRef.current) return;
          if (rvfcHandleRef.current) {
            const stale = rvfcHandleRef.current;
            (stale.video as VideoWithRvfc).cancelVideoFrameCallback?.(stale.id);
            rvfcHandleRef.current = null;
          }
          processFrameAt(performance.now(), false);
          scheduleVideoOrRaf();
        }, 220);
      } else {
        rafRef.current = requestAnimationFrame((now) => {
          processFrameAt(now, false);
          scheduleVideoOrRaf();
        });
      }
    };

    scheduleVideoOrRaf();
  }, []);

  const startDetector = useCallback(async () => {
    if (isActiveRef.current || isStartingCameraRef.current || !isMountedRef.current) return;
    isStartingCameraRef.current = true;
    const startGen = ++cameraStartGenRef.current;
    setUiState((prev) => ({
      ...prev,
      isCameraTransitioning: true,
      cameraError: null,
      userStoppedDetector: false,
    }));

    if (!navigator.mediaDevices?.getUserMedia) {
      isStartingCameraRef.current = false;
      setUiState((prev) => ({
        ...prev,
        isCameraTransitioning: false,
        isDetectorActive: false,
        cameraError: 'Cámara frontal no disponible en este navegador',
      }));
      return;
    }

    let acquiredStream: MediaStream | null = null;
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          facingMode: 'user',
          width: { ideal: 640 },
          height: { ideal: 480 },
          frameRate: { ideal: 60 },
        },
        audio: false,
      });
      acquiredStream = stream;

      if (!isMountedRef.current || cameraStartGenRef.current !== startGen) {
        stream.getTracks().forEach((track) => track.stop());
        return;
      }

      streamRef.current = stream;
      const facingMode = stream.getVideoTracks()[0]?.getSettings?.().facingMode;
      const mirror = resolveMirrorForFacingMode(facingMode);
      settingsRef.current = { ...settingsRef.current, mirrorHorizontal: mirror };
      processorRef.current?.updateMirrorHorizontal(mirror);
      lastProcessedVideoTimeRef.current = -1;
      lastTimeAdvancedAtRef.current = 0;
      setHasCameraPermission(true);
      setCameraPermissionState('granted');

      if (landmarkerRef.current) {
        const cached = await landmarkerRef.current.checkCachedModel();
        if (!isMountedRef.current || cameraStartGenRef.current !== startGen) {
          stream.getTracks().forEach((track) => track.stop());
          if (streamRef.current === stream) {
            streamRef.current = null;
          }
          return;
        }
        setUiState((prev) => ({ ...prev, handModelState: cached }));
        if (cached.status === 'ready') {
          void initializeEngineWithErrorSync(
            landmarkerRef.current,
            () => !isMountedRef.current || cameraStartGenRef.current !== startGen,
          );
        }
      }

      isStartingCameraRef.current = false;
      isActiveRef.current = true;
      setUiState((prev) => ({
        ...prev,
        isDetectorActive: true,
        isCameraTransitioning: false,
        cameraError: null,
        telemetry: {
          ...prev.telemetry,
          mirrorHorizontal: mirror,
        },
      }));

      runAnalysisLoop();
    } catch (err) {
      acquiredStream?.getTracks().forEach((track) => track.stop());
      isStartingCameraRef.current = false;
      if (!isMountedRef.current || cameraStartGenRef.current !== startGen) {
        return;
      }
      const errName = err instanceof DOMException ? err.name : '';
      const denied = errName === 'NotAllowedError' || errName === 'PermissionDeniedError';
      if (denied) {
        setHasCameraPermission(false);
        setCameraPermissionState('denied');
      }
      setUiState((prev) => ({
        ...prev,
        isDetectorActive: false,
        isCameraTransitioning: false,
        cameraError: denied
          ? 'Permiso de cámara requerido o revocado'
          : 'Error al iniciar la cámara frontal',
      }));
    }
  }, [initializeEngineWithErrorSync, runAnalysisLoop]);

  // Support ?autostart=1 for automated flows
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    if (params.get('autostart') === '1') {
      void startDetector();
    }
  }, [startDetector]);

  const handleToggleSoftPause = useCallback(() => {
    const processor = processorRef.current;
    if (!processor) return;
    const paused = processor.toggleUserSoftPause();
    if (paused) {
      wandCursorBus.publish({
        visible: false,
        x: 0.5,
        y: 0.5,
        isClickLocked: false,
        isDragging: false,
        actionProgress: 0,
        lastClickTimestamp: 0,
      });
    }
    setUiState((prev) => ({
      ...prev,
      telemetry: {
        ...prev.telemetry,
        isUserSoftPaused: paused,
        ...(paused
          ? {
              isWandActive: false,
              isWandClickLocked: false,
              isWandDragging: false,
              pointerPosition: null,
            }
          : {}),
        pipelineStage: paused
          ? PipelineStage.SLEEP_USER_PAUSED
          : PipelineStage.ACTIVE_TRACKING,
      },
    }));
  }, []);

  const handleToggleBackground = useCallback(
    async (enable: boolean) => {
      if (enable) {
        if (!isActiveRef.current) {
          await startDetector();
        }
        if (isActiveRef.current) {
          setUiState((prev) => ({ ...prev, isBackgroundRunning: true }));
          if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
            try {
              activeNotificationRef.current?.close();
              activeNotificationRef.current = new Notification('GestoCam activo', {
                body: 'El detector de gestos sigue funcionando.',
                tag: 'gestocam-active',
              });
            } catch {
              // Notification constructor can fail in some PWA/sandbox frames
            }
          }
          void tryEnterPictureInPicture(videoRef.current);
        }
      } else {
        activeNotificationRef.current?.close();
        activeNotificationRef.current = null;
        void tryExitPictureInPicture();
        setUiState((prev) => ({ ...prev, isBackgroundRunning: false }));
      }
    },
    [startDetector],
  );

  const handleSetAccessibilityEnabled = useCallback((enabled: boolean) => {
    writeStoredAccessibilityEnabled(enabled);
    setUiState((prev) => ({ ...prev, isAccessibilityEnabled: enabled }));
  }, []);

  const handleChangeWandMode = useCallback((mode: WandPointerMode) => {
    writeStoredWandMode(mode);
    settingsRef.current = { ...settingsRef.current, wandPointerMode: mode };
    processorRef.current?.updateWandMode(mode);
    setUiState((prev) => ({
      ...prev,
      wandPointerMode: mode,
      telemetry: {
        ...prev.telemetry,
        wandMode: mode,
        ...(mode === WandPointerMode.OFF
          ? {
              isWandActive: false,
              isWandClickLocked: false,
              isWandDragging: false,
              pointerPosition: null,
              wandEntryProgress: 0,
              wandActionProgress: 0,
            }
          : {}),
      },
    }));
    if (mode === WandPointerMode.OFF) {
      wandCursorBus.publish({
        visible: false,
        x: 0.5,
        y: 0.5,
        isClickLocked: false,
        isDragging: false,
        actionProgress: 0,
        lastClickTimestamp: 0,
      });
    }
  }, []);

  const handleRequestNotificationPermission = useCallback(async (): Promise<boolean> => {
    if (typeof Notification === 'undefined') {
      setHasNotificationPermission(false);
      return false;
    }
    if (Notification.permission === 'granted') {
      setHasNotificationPermission(true);
      return true;
    }
    if (Notification.permission === 'denied') {
      setHasNotificationPermission(false);
      return false;
    }
    try {
      const status = await Notification.requestPermission();
      const granted = status === 'granted';
      setHasNotificationPermission(granted);
      return granted;
    } catch {
      setHasNotificationPermission(false);
      return false;
    }
  }, []);

  return (
    <div className="h-[100dvh] w-full overflow-hidden bg-black text-[#F5F5F7] flex flex-col">
      {/* CenterAlignedTopAppBar */}
      <header className="w-full h-10 [@media(min-height:540px)]:h-12 bg-black/95 border-b border-white/[0.08] flex items-center justify-center shrink-0 z-30">
        <h1 className="font-display text-[17px] leading-[22px] font-semibold text-[#F5F5F7] tracking-tight whitespace-nowrap shrink-0">
          GestoCam
        </h1>
      </header>

      <main className="flex-1 min-h-0 w-full relative overflow-hidden">
        <DetectorScreen
          uiState={uiState}
          hasCameraPermission={hasCameraPermission}
          cameraPermissionState={cameraPermissionState}
          hasNotificationPermission={hasNotificationPermission}
          videoRef={attachVideoElement}
          onStartDetector={() => {
            void startDetector();
          }}
          onStopDetector={stopCameraStream}
          onToggleSoftPause={handleToggleSoftPause}
          onToggleBackground={(enable) => {
            void handleToggleBackground(enable);
          }}
          onToggleAccessibility={handleSetAccessibilityEnabled}
          onRequestNotificationPermission={handleRequestNotificationPermission}
          onDownloadHandModel={() => {
            void handleDownloadHandModel();
          }}
          onCancelDownloadHandModel={handleCancelDownloadHandModel}
          onChangeWandMode={handleChangeWandMode}
        />
      </main>

      <WandCursorOverlay
        visible={
          uiState.isDetectorActive &&
          !uiState.telemetry.isUserSoftPaused &&
          uiState.telemetry.isWandActive
        }
        cursorPosition={uiState.telemetry.pointerPosition}
        isClickLocked={uiState.telemetry.isWandClickLocked}
        isDragging={uiState.telemetry.isWandDragging}
        actionProgress={uiState.telemetry.wandActionProgress}
        lastClickTimestamp={uiState.telemetry.lastWandClickTimestamp}
      />
    </div>
  );
}
