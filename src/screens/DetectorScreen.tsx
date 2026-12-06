import { useEffect, useRef, useState, type Ref } from 'react';
import { AnimatePresence, motion, useReducedMotion } from 'motion/react';
import {
  DEVICE_ACTION_METADATA,
  defaultActionFor,
  GESTURE_METADATA,
  type GestureType,
  type HandModelState,
  type MainUiState,
  MINIMALIST_ACTIVE_GESTURES,
  WAND_POINTER_MODE_META,
  WandPointerMode,
} from '../model/gestureModels';
import { CameraHudView } from '../components/CameraHudView';
import { AccessibilityDialog, NotificationDeniedDialog } from '../components/Dialogs';
import {
  AccessibilityIcon,
  AutoAwesomeIcon,
  CloseIcon,
  ControlDeckIcon,
  GestureIcon,
  GuideIcon,
  LayersIcon,
  PauseIcon,
  PlayIcon,
  PointerWandIcon,
  PowerIcon,
  ShieldCheckIcon,
  VideocamIcon,
} from '../components/GestureIcon';
import { Bell } from 'lucide-react';

type GestoScreenTab = 'camera' | 'controls' | 'guide' | 'auth';

const SCREEN_TABS: readonly {
  id: GestoScreenTab;
  label: string;
  title: string;
  subtitle: string;
}[] = [
  {
    id: 'camera',
    label: 'Cámara',
    title: 'Cámara',
    subtitle: 'Visor en vivo',
  },
  {
    id: 'controls',
    label: 'Controles',
    title: 'Controles',
    subtitle: 'Modos y funcionamiento',
  },
  {
    id: 'guide',
    label: 'Guía',
    title: 'Guía',
    subtitle: 'Gestos, puntero y modos',
  },
  {
    id: 'auth',
    label: 'Autorización',
    title: 'Autorización',
    subtitle: 'Permisos del sistema',
  },
];

const SHEET_SPRING = {
  type: 'spring' as const,
  stiffness: 340,
  damping: 32,
  mass: 0.88,
};

const DOCK_SPRING = {
  type: 'spring' as const,
  stiffness: 430,
  damping: 34,
};

interface DetectorScreenProps {
  uiState: MainUiState;
  hasCameraPermission: boolean;
  cameraPermissionState?: 'granted' | 'denied' | 'prompt';
  hasNotificationPermission: boolean;
  videoRef: Ref<HTMLVideoElement>;
  onStartDetector: () => void;
  onStopDetector: () => void;
  onToggleSoftPause: () => void;
  onToggleBackground: (enable: boolean) => void;
  onToggleAccessibility: (enabled: boolean) => void;
  onRequestNotificationPermission: () => Promise<boolean>;
  onDownloadHandModel: () => void;
  onCancelDownloadHandModel: () => void;
  onChangeWandMode?: (mode: WandPointerMode) => void;
}

export function DetectorScreen({
  uiState,
  hasCameraPermission,
  cameraPermissionState = hasCameraPermission ? 'granted' : 'prompt',
  hasNotificationPermission,
  videoRef,
  onStartDetector,
  onStopDetector,
  onToggleSoftPause,
  onToggleBackground,
  onToggleAccessibility,
  onRequestNotificationPermission,
  onDownloadHandModel,
  onCancelDownloadHandModel,
  onChangeWandMode = () => {},
}: DetectorScreenProps) {
  const [activeTab, setActiveTab] = useState<GestoScreenTab>('camera');
  const prevTabRef = useRef<GestoScreenTab>('camera');
  const [sheetDirection, setSheetDirection] = useState(1);
  const [showAccessibilityDialog, setShowAccessibilityDialog] = useState(false);
  const [notifDialogContext, setNotifDialogContext] = useState<'background' | 'auth' | null>(null);
  const shouldReduceMotion = useReducedMotion();

  const selectTab = (next: GestoScreenTab) => {
    if (next === activeTab) return;
    const prevIdx = SCREEN_TABS.findIndex((t) => t.id === activeTab);
    const nextIdx = SCREEN_TABS.findIndex((t) => t.id === next);
    setSheetDirection(nextIdx >= prevIdx ? 1 : -1);
    prevTabRef.current = activeTab;
    setActiveTab(next);
  };

  useEffect(() => {
    if (activeTab === 'camera') return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setActiveTab('camera');
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [activeTab]);

  const isPortraitFeed =
    uiState.telemetry.frameWidth > 0 &&
    uiState.telemetry.frameHeight > 0 &&
    uiState.telemetry.frameHeight > uiState.telemetry.frameWidth;

  const needsAuthorization =
    !hasCameraPermission ||
    !uiState.isAccessibilityEnabled ||
    uiState.handModelState.status !== 'ready';

  const adaptiveAspectClass = isPortraitFeed
    ? 'aspect-[3/4] max-h-[calc(100dvh-210px)] max-w-[min(380px,calc((100dvh-210px)*3/4))] mx-auto [@media(max-height:499px)]:max-h-[calc(100dvh-118px)] [@media(max-height:499px)]:max-w-[max(112px,calc((100dvh-118px)*3/4))]'
    : 'aspect-[16/9] min-[720px]:aspect-[16/10] max-h-[calc(100dvh-225px)] max-w-[min(820px,calc((100dvh-225px)*16/10))] mx-auto [@media(max-height:499px)]:aspect-[16/9] [@media(max-height:499px)]:max-h-[calc(100dvh-120px)] [@media(max-height:499px)]:max-w-[max(210px,calc((100dvh-120px)*16/9))]';

  const handleToggleBackground = async (enable: boolean) => {
    if (!enable) {
      onToggleBackground(false);
      return;
    }

    if (hasNotificationPermission) {
      onToggleBackground(true);
      return;
    }

    if (typeof Notification !== 'undefined' && Notification.permission === 'default') {
      const granted = await onRequestNotificationPermission();
      if (granted) {
        onToggleBackground(true);
        return;
      }
    }

    setNotifDialogContext('background');
  };

  const handleRequestNotificationsFromAuth = async () => {
    if (hasNotificationPermission) return;
    if (typeof Notification !== 'undefined' && Notification.permission === 'default') {
      const granted = await onRequestNotificationPermission();
      if (granted) return;
    }
    setNotifDialogContext('auth');
  };

  const isSheetOpen = activeTab !== 'camera';
  const activeTabMeta = SCREEN_TABS.find((t) => t.id === activeTab) ?? SCREEN_TABS[0];

  const renderDockIcon = (id: GestoScreenTab, active: boolean) => {
    const cls = `w-3.5 h-3.5 sm:w-4 sm:h-4 shrink-0 ${active ? 'text-[#09090B]' : 'text-[#D6D3CB]'}`;
    switch (id) {
      case 'camera':
        return <VideocamIcon className={cls} aria-hidden="true" />;
      case 'controls':
        return <ControlDeckIcon className={cls} aria-hidden="true" />;
      case 'guide':
        return <GuideIcon className={cls} aria-hidden="true" />;
      case 'auth':
        return <ShieldCheckIcon className={cls} aria-hidden="true" />;
    }
  };

  const renderSheetHeaderIcon = (id: GestoScreenTab) => {
    switch (id) {
      case 'controls':
        return <ControlDeckIcon className="w-[18px] h-[18px] text-[#F5F5F7]" aria-hidden="true" />;
      case 'guide':
        return <GuideIcon className="w-[18px] h-[18px] text-[#F5F5F7]" aria-hidden="true" />;
      case 'auth':
        return <ShieldCheckIcon className="w-[18px] h-[18px] text-[#F5F5F7]" aria-hidden="true" />;
      default:
        return <VideocamIcon className="w-[18px] h-[18px] text-[#F5F5F7]" aria-hidden="true" />;
    }
  };

  return (
    <div className="w-full h-full flex flex-col overflow-hidden bg-black relative">
      {/* Spatial Layered Stage */}
      <div className="flex-1 min-h-0 relative overflow-hidden">
        {/* LAYER 0: Camera Base Stage (Strictly camera visor + primary controls, zero selectors) */}
        <motion.div
          aria-hidden={isSheetOpen}
          data-testid="camera_base_stage"
          animate={
            isSheetOpen
              ? {
                  scale: shouldReduceMotion ? 1 : 0.925,
                  y: shouldReduceMotion ? 0 : -10,
                  opacity: 0.42,
                  filter: shouldReduceMotion ? 'none' : 'blur(5px)',
                }
              : {
                  scale: 1,
                  y: 0,
                  opacity: 1,
                  filter: 'blur(0px)',
                }
          }
          transition={shouldReduceMotion ? { duration: 0 } : SHEET_SPRING}
          className={`w-full h-full flex items-center justify-center px-3.5 sm:px-6 py-2 will-change-transform origin-top ${
            isSheetOpen ? 'pointer-events-none select-none' : ''
          }`}
        >
          <div className="w-full h-full max-w-[880px] flex flex-col [@media(max-height:499px)]:flex-row items-center justify-center gap-3 [@media(max-height:499px)]:gap-4">
            <div className="w-full [@media(max-height:499px)]:flex-1 min-w-0 flex justify-center">
              <CameraHudView
                isDetectorActive={uiState.isDetectorActive}
                hasCameraPermission={hasCameraPermission}
                isBackgroundRunning={uiState.isBackgroundRunning}
                isCameraYielded={uiState.isCameraYielded}
                telemetry={uiState.telemetry}
                handModelState={uiState.handModelState}
                cameraError={uiState.cameraError}
                videoRef={videoRef}
                mirrorHorizontal={uiState.telemetry.mirrorHorizontal}
                aspectClassName={adaptiveAspectClass}
              />
            </div>

            <div className="w-full max-w-[540px] [@media(max-height:499px)]:w-[345px] [@media(max-height:499px)]:shrink-0 flex flex-col gap-2.5">
              <CameraActionButtonsRow
                uiState={uiState}
                hasCameraPermission={hasCameraPermission}
                onStartOrAllow={onStartDetector}
                onStopDetector={onStopDetector}
                onToggleSoftPause={onToggleSoftPause}
              />
            </div>
          </div>
        </motion.div>

        {/* LAYER 1+: Superimposed Spatial Liquid Glass Sheet Screens */}
        <AnimatePresence>
          {isSheetOpen && (
            <motion.div
              key="layered-sheet-backdrop"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={shouldReduceMotion ? { duration: 0 } : { duration: 0.22 }}
              className="absolute inset-0 z-20 flex flex-col items-center justify-end sm:justify-center px-2.5 sm:px-6 pt-4 sm:pt-6 pb-2 bg-black/48"
              onClick={(e) => {
                if (e.target === e.currentTarget) {
                  selectTab('camera');
                }
              }}
            >
              <motion.div
                key="layered-sheet-container"
                role="dialog"
                aria-modal="false"
                aria-label={activeTabMeta.title}
                data-testid={`screen_sheet_${activeTab}`}
                initial={
                  shouldReduceMotion
                    ? { opacity: 0 }
                    : { opacity: 0, y: 68, scale: 0.94 }
                }
                animate={
                  shouldReduceMotion
                    ? { opacity: 1 }
                    : { opacity: 1, y: 0, scale: 1 }
                }
                exit={
                  shouldReduceMotion
                    ? { opacity: 0 }
                    : { opacity: 0, y: 56, scale: 0.95 }
                }
                transition={shouldReduceMotion ? { duration: 0 } : SHEET_SPRING}
                drag={shouldReduceMotion ? false : 'y'}
                dragConstraints={{ top: 0, bottom: 0 }}
                dragElastic={{ top: 0.04, bottom: 0.35 }}
                onDragEnd={(_, info) => {
                  if (info.offset.y > 76 || info.velocity.y > 420) {
                    selectTab('camera');
                  }
                }}
                className="w-full max-w-[840px] max-h-full flex flex-col items-center will-change-transform"
              >
                {/* Stacked Deck Card Rim Peek behind the foreground Liquid Glass sheet */}
                <div
                  aria-hidden="true"
                  className="w-[88%] h-3.5 -mb-1.5 rounded-t-[22px] liquid-sheet-peek pointer-events-none"
                />

                {/* Foreground Liquid Glass Sheet */}
                <div className="w-full max-h-[calc(100%-8px)] rounded-[28px] liquid-sheet-surface flex flex-col overflow-hidden">
                  {/* Top Grabber + Sheet Header */}
                  <div className="shrink-0 pt-2 pb-2.5 px-4 sm:px-5 border-b border-white/[0.09] flex flex-col gap-2">
                    <div
                      aria-hidden="true"
                      className="w-10 h-1 rounded-full bg-white/25 mx-auto"
                    />
                    <div className="flex items-center justify-between gap-3">
                      <div className="flex items-center gap-2.5 min-w-0">
                        <div className="w-8 h-8 rounded-full bg-white/[0.08] border border-white/[0.16] flex items-center justify-center shrink-0">
                          {renderSheetHeaderIcon(activeTab)}
                        </div>
                        <div className="min-w-0">
                          <h2 className="text-[15px] leading-[20px] font-semibold text-[#F5F5F7] truncate">
                            {activeTabMeta.title}
                          </h2>
                          <p className="text-[11px] leading-[14px] text-[#A8A6A0] truncate">
                            {activeTabMeta.subtitle}
                          </p>
                        </div>
                      </div>

                      <button
                        type="button"
                        data-testid="close_sheet_button"
                        aria-label="Volver a cámara"
                        onClick={() => selectTab('camera')}
                        className="min-h-[38px] px-3 rounded-full liquid-btn-glass text-[12px] font-medium flex items-center gap-1.5 cursor-pointer shrink-0 whitespace-nowrap"
                      >
                        <CloseIcon className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>Cerrar</span>
                      </button>
                    </div>
                  </div>

                  {/* Sheet Body with Fluid Horizontal+Depth Screen Transitions */}
                  <div className="flex-1 min-h-0 overflow-y-auto overscroll-contain p-3.5 sm:p-5">
                    <AnimatePresence mode="wait" custom={sheetDirection}>
                      <motion.div
                        key={activeTab}
                        custom={sheetDirection}
                        initial={
                          shouldReduceMotion
                            ? { opacity: 0 }
                            : { opacity: 0, x: sheetDirection * 44, scale: 0.97 }
                        }
                        animate={
                          shouldReduceMotion
                            ? { opacity: 1 }
                            : { opacity: 1, x: 0, scale: 1 }
                        }
                        exit={
                          shouldReduceMotion
                            ? { opacity: 0 }
                            : { opacity: 0, x: sheetDirection * -44, scale: 0.97 }
                        }
                        transition={
                          shouldReduceMotion
                            ? { duration: 0 }
                            : { type: 'spring', stiffness: 380, damping: 34, mass: 0.8 }
                        }
                        className="will-change-transform"
                      >
                        {activeTab === 'controls' && (
                          <div className="grid grid-cols-1 min-[700px]:grid-cols-12 gap-3.5 items-stretch">
                            <div className="min-[700px]:col-span-7 flex flex-col">
                              <ControlModesCard
                                wandMode={uiState.wandPointerMode}
                                isWandActive={
                                  uiState.isDetectorActive && uiState.telemetry.isWandActive
                                }
                                isWandDragging={
                                  uiState.isDetectorActive && uiState.telemetry.isWandDragging
                                }
                                onChangeWandMode={onChangeWandMode}
                              />
                            </div>
                            <div className="min-[700px]:col-span-5 flex flex-col">
                              <BackgroundControlCard
                                uiState={uiState}
                                hasNotificationPermission={hasNotificationPermission}
                                onToggleBackground={(enable) => {
                                  void handleToggleBackground(enable);
                                }}
                              />
                            </div>
                          </div>
                        )}

                        {activeTab === 'guide' && (
                          <GuideScreenContent lastGesture={uiState.telemetry.lastDetectedGesture} />
                        )}

                        {activeTab === 'auth' && (
                          <AuthorizationScreenContent
                            hasCameraPermission={hasCameraPermission}
                            cameraPermissionState={cameraPermissionState}
                            hasNotificationPermission={hasNotificationPermission}
                            isAccessibilityEnabled={uiState.isAccessibilityEnabled}
                            handModelState={uiState.handModelState}
                            onRequestCamera={onStartDetector}
                            onToggleAccessibility={(enable) => {
                              if (enable) {
                                setShowAccessibilityDialog(true);
                              } else {
                                onToggleAccessibility(false);
                              }
                            }}
                            onRequestNotifications={() => {
                              void handleRequestNotificationsFromAuth();
                            }}
                            onDownloadHandModel={onDownloadHandModel}
                            onCancelDownloadHandModel={onCancelDownloadHandModel}
                          />
                        )}
                      </motion.div>
                    </AnimatePresence>
                  </div>
                </div>
              </motion.div>
            </motion.div>
          )}
        </AnimatePresence>
      </div>

      {/* Bottom Floating Apple Liquid Glass Dock */}
      <div className="shrink-0 pb-2.5 pt-1 [@media(max-height:499px)]:pb-1.5 [@media(max-height:499px)]:pt-0.5 px-2 sm:px-3 flex justify-center z-40">
        <nav
          aria-label="Navegación principal"
          data-testid="floating_screen_dock"
          className="liquid-dock-bar rounded-full p-1 flex items-center justify-between gap-0.5 sm:gap-1 w-full max-w-[396px] sm:w-auto sm:max-w-full"
        >
          {SCREEN_TABS.map((tab) => {
            const isActive = activeTab === tab.id;
            const showLiveCameraDot =
              tab.id === 'camera' && uiState.isDetectorActive && activeTab !== 'camera';
            const showLiveControlsDot =
              tab.id === 'controls' &&
              uiState.isDetectorActive &&
              uiState.telemetry.isWandActive &&
              activeTab !== 'controls';
            const showAuthAmberDot =
              tab.id === 'auth' && needsAuthorization && activeTab !== 'auth';

            return (
              <button
                key={tab.id}
                type="button"
                data-testid={`nav_tab_${tab.id}`}
                aria-current={isActive ? 'page' : undefined}
                onClick={() => selectTab(tab.id)}
                className="relative min-h-[40px] [@media(max-height:499px)]:min-h-[34px] px-2 sm:px-4 rounded-full flex items-center justify-center gap-1 sm:gap-1.5 cursor-pointer whitespace-nowrap shrink-0 transition-colors"
              >
                {isActive && (
                  <motion.span
                    layoutId="gestocam_dock_pill"
                    transition={shouldReduceMotion ? { duration: 0 } : DOCK_SPRING}
                    className="absolute inset-0 rounded-full liquid-dock-pill"
                  />
                )}
                <span className="relative z-10 flex items-center justify-center gap-1 sm:gap-1.5">
                  {renderDockIcon(tab.id, isActive)}
                  <span
                    className={`text-[11px] sm:text-[12px] leading-[15px] font-semibold ${
                      isActive ? 'text-[#09090B]' : 'text-[#E8E6E0]'
                    }`}
                  >
                    {tab.label}
                  </span>
                  {(showLiveCameraDot || showLiveControlsDot || showAuthAmberDot) && (
                    <span
                      aria-hidden="true"
                      className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                        showLiveCameraDot || showLiveControlsDot ? 'bg-[#30D158]' : 'bg-[#FFB340]'
                      }`}
                    />
                  )}
                </span>
              </button>
            );
          })}
        </nav>
      </div>

      <AccessibilityDialog
        open={showAccessibilityDialog}
        onDismiss={() => setShowAccessibilityDialog(false)}
        onConfirm={() => {
          setShowAccessibilityDialog(false);
          onToggleAccessibility(true);
        }}
      />

      <NotificationDeniedDialog
        open={notifDialogContext !== null}
        showContinueOption={notifDialogContext === 'background'}
        permissionState={
          typeof Notification !== 'undefined' ? Notification.permission : 'unsupported'
        }
        onCancel={() => setNotifDialogContext(null)}
        onContinueAnyway={() => {
          setNotifDialogContext(null);
          onToggleBackground(true);
        }}
        onRequestPermission={() => {
          const fromBg = notifDialogContext === 'background';
          setNotifDialogContext(null);
          void onRequestNotificationPermission().then((granted) => {
            if (fromBg || granted) {
              if (fromBg) onToggleBackground(true);
            }
          });
        }}
      />
    </div>
  );
}

function CameraActionButtonsRow({
  uiState,
  hasCameraPermission,
  onStartOrAllow,
  onStopDetector,
  onToggleSoftPause,
}: {
  uiState: MainUiState;
  hasCameraPermission: boolean;
  onStartOrAllow: () => void;
  onStopDetector: () => void;
  onToggleSoftPause: () => void;
}) {
  if (!uiState.isDetectorActive) {
    const label = uiState.isCameraTransitioning
      ? 'Preparando cámara…'
      : !hasCameraPermission
        ? 'Permitir cámara'
        : 'Empezar';

    return (
      <div className="w-full flex gap-2.5">
        <button
          type="button"
          data-testid="toggle_detector_button"
          disabled={uiState.isCameraTransitioning}
          onClick={onStartOrAllow}
          className="flex-1 h-[48px] [@media(max-height:499px)]:h-[44px] rounded-full liquid-btn-pearl font-semibold text-[14px] leading-[20px] flex items-center justify-center gap-2 disabled:opacity-55 cursor-pointer whitespace-nowrap shrink-0"
        >
          {!hasCameraPermission ? (
            <VideocamIcon className="w-5 h-5" aria-hidden="true" />
          ) : (
            <PlayIcon className="w-5 h-5" aria-hidden="true" />
          )}
          <span>{label}</span>
        </button>
      </div>
    );
  }

  const isSoftPaused = uiState.telemetry.isUserSoftPaused;

  return (
    <div className="w-full flex gap-2.5">
      <button
        type="button"
        data-testid="soft_pause_button"
        onClick={onToggleSoftPause}
        className={`flex-1 h-[48px] [@media(max-height:499px)]:h-[44px] rounded-full font-semibold text-[14px] leading-[20px] flex items-center justify-center gap-2 cursor-pointer whitespace-nowrap shrink-0 ${
          isSoftPaused ? 'liquid-btn-amber' : 'liquid-btn-glass'
        }`}
      >
        {isSoftPaused ? (
          <PlayIcon className="w-5 h-5" aria-hidden="true" />
        ) : (
          <PauseIcon className="w-5 h-5" aria-hidden="true" />
        )}
        <span>{isSoftPaused ? 'Reanudar' : 'Pausar'}</span>
      </button>

      <button
        type="button"
        data-testid="stop_detector_button"
        disabled={uiState.isCameraTransitioning}
        onClick={onStopDetector}
        className="h-[48px] [@media(max-height:499px)]:h-[44px] px-5 rounded-full liquid-btn-crimson font-semibold text-[14px] leading-[20px] flex items-center justify-center gap-1.5 disabled:opacity-55 cursor-pointer whitespace-nowrap shrink-0"
      >
        <PowerIcon className="w-[18px] h-[18px]" aria-hidden="true" />
        <span>Apagar</span>
      </button>
    </div>
  );
}

const WAND_MODES_ORDER: readonly WandPointerMode[] = [
  WandPointerMode.AUTO_WAND,
  WandPointerMode.ALWAYS_ON,
  WandPointerMode.OFF,
];

function ControlModesCard({
  wandMode,
  isWandActive,
  isWandDragging,
  onChangeWandMode,
}: {
  wandMode: WandPointerMode;
  isWandActive: boolean;
  isWandDragging: boolean;
  onChangeWandMode: (mode: WandPointerMode) => void;
}) {
  const activeMeta = WAND_POINTER_MODE_META[wandMode];

  return (
    <div
      data-testid="wand_pointer_card"
      className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex flex-col gap-3 flex-1"
      style={{
        borderColor: isWandDragging
          ? 'rgba(255, 179, 64, 0.52)'
          : isWandActive
            ? 'rgba(48, 209, 88, 0.42)'
            : 'rgba(255, 255, 255, 0.13)',
      }}
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2.5 min-w-0">
          <div
            className={`w-8 h-8 rounded-full flex items-center justify-center shrink-0 border ${
              isWandDragging
                ? 'bg-[#FFB340]/16 border-[#FFB340]/40'
                : isWandActive
                  ? 'bg-[#30D158]/16 border-[#30D158]/40'
                  : 'bg-white/[0.06] border-white/[0.14]'
            }`}
          >
            <PointerWandIcon
              className={`w-4 h-4 ${
                isWandDragging
                  ? 'text-[#FFB340]'
                  : isWandActive
                    ? 'text-[#30D158]'
                    : 'text-[#F5F5F7]'
              }`}
            />
          </div>
          <h3 className="text-[14px] leading-[20px] font-semibold text-[#F5F5F7]">
            Modo de control
          </h3>
        </div>
        {isWandActive && (
          <span
            className={`px-2.5 py-0.5 rounded-full font-mono-hud text-[10px] font-medium shrink-0 border whitespace-nowrap ${
              isWandDragging
                ? 'bg-[#FFB340]/15 border-[#FFB340]/40 text-[#FFD180]'
                : 'bg-[#30D158]/15 border-[#30D158]/35 text-[#9FF5B4]'
            }`}
          >
            {isWandDragging ? 'Pulsando (3)' : 'Puntero activo'}
          </span>
        )}
      </div>

      <div
        className="grid grid-cols-3 gap-1 p-1 rounded-[16px] liquid-segmented-track"
        role="group"
        aria-label="Modo de control"
      >
        {WAND_MODES_ORDER.map((mode) => {
          const meta = WAND_POINTER_MODE_META[mode];
          const selected = wandMode === mode;
          return (
            <button
              key={mode}
              type="button"
              data-testid={`wand_mode_${mode.toLowerCase()}`}
              aria-pressed={selected}
              onClick={() => onChangeWandMode(mode)}
              className={`min-h-[40px] px-2 py-1.5 rounded-[12px] text-[12px] leading-[16px] font-semibold transition-all cursor-pointer truncate whitespace-nowrap ${
                selected
                  ? 'liquid-segmented-pill'
                  : 'text-[#A8A6A0] hover:text-[#F5F5F7] border border-transparent'
              }`}
            >
              {meta.shortLabel}
            </button>
          );
        })}
      </div>

      <p
        data-testid="wand_mode_description"
        className="text-[12px] leading-[16px] text-[#A8A6A0]"
      >
        {activeMeta.description}
      </p>
    </div>
  );
}

function BackgroundControlCard({
  uiState,
  hasNotificationPermission,
  onToggleBackground,
}: {
  uiState: MainUiState;
  hasNotificationPermission: boolean;
  onToggleBackground: (enable: boolean) => void;
}) {
  const active = uiState.isBackgroundRunning;
  const subtitle = active
    ? 'Activo con ventana flotante'
    : 'Ventana flotante al cambiar de pestaña';

  return (
    <div
      data-testid="background_control_card"
      className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex items-center gap-3 flex-1"
      style={{
        borderColor: active ? 'rgba(48, 209, 88, 0.38)' : 'rgba(255, 255, 255, 0.13)',
      }}
    >
      <div
        className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
          active ? 'bg-[#30D158]/15 border-[#30D158]/35' : 'bg-white/[0.06] border-white/[0.14]'
        }`}
      >
        <LayersIcon
          className={`w-[18px] h-[18px] ${active ? 'text-[#30D158]' : 'text-[#F5F5F7]'}`}
          aria-hidden="true"
        />
      </div>

      <div className="flex-1 min-w-0">
        <p className="text-[14px] leading-[20px] font-semibold text-[#F5F5F7]">
          Usar fuera de la app
        </p>
        <p
          className={`text-[12px] leading-[16px] ${
            active && !hasNotificationPermission ? 'text-[#FFB340]' : 'text-[#A8A6A0]'
          }`}
        >
          {subtitle}
        </p>
      </div>

      <button
        type="button"
        role="switch"
        aria-checked={active}
        aria-label="Usar fuera de la app"
        data-testid="background_service_switch"
        onClick={() => onToggleBackground(!active)}
        className={`relative w-[52px] h-[32px] rounded-full transition-colors shrink-0 cursor-pointer border ${
          active
            ? 'bg-[#F5F5F7] border-white/85 shadow-[inset_0_1px_0_rgba(255,255,255,0.9),0_0_16px_rgba(255,255,255,0.18)]'
            : 'bg-white/[0.1] border-white/[0.16]'
        }`}
      >
        <span
          className={`absolute top-1/2 -translate-y-1/2 rounded-full transition-all shadow-sm ${
            active ? 'right-1 w-6 h-6 bg-[#09090B]' : 'left-1.5 w-4 h-4 bg-[#D6D3CB]'
          }`}
        />
      </button>
    </div>
  );
}

function GuideScreenContent({ lastGesture }: { lastGesture: GestureType | null }) {
  return (
    <div className="flex flex-col gap-4">
      {/* 5 Gestos principales */}
      <section data-testid="gesture_guide_card" className="flex flex-col gap-2.5">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-[13px] leading-[18px] font-semibold text-[#F5F5F7]">
            Gestos rápidos
          </h3>
          <span className="text-[11px] leading-[15px] text-[#A8A6A0]">
            Palma abierta = reposo seguro
          </span>
        </div>

        <div className="grid grid-cols-1 min-[680px]:grid-cols-2 gap-2.5">
          {MINIMALIST_ACTIVE_GESTURES.map((gesture) => {
            const meta = GESTURE_METADATA[gesture];
            const action = DEVICE_ACTION_METADATA[defaultActionFor(gesture)];
            const isLast = lastGesture === gesture;

            return (
              <div
                key={gesture}
                data-testid={`gesture_guide_row_${gesture.toLowerCase()}`}
                className={`rounded-[16px] px-3.5 py-2.5 flex items-center gap-3 border transition-colors ${
                  isLast ? 'bg-[#30D158]/10 border-[#30D158]/40' : 'liquid-glass-subcard'
                }`}
              >
                <div
                  className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
                    isLast
                      ? 'bg-[#30D158]/18 border-[#30D158]/45'
                      : 'bg-white/[0.06] border-white/[0.14]'
                  }`}
                >
                  <GestureIcon
                    gesture={gesture}
                    className={`w-[18px] h-[18px] ${
                      isLast ? 'text-[#30D158]' : 'text-[#E8E6E0]'
                    }`}
                  />
                </div>
                <div className="flex-1 min-w-0">
                  <p className="text-[13px] leading-[18px] font-semibold text-[#F5F5F7]">
                    {action.displayName}
                  </p>
                  <p className="text-[11px] leading-[15px] text-[#A8A6A0]">
                    {meta.description}
                  </p>
                </div>
                {isLast && (
                  <span className="px-2.5 py-0.5 rounded-full bg-[#30D158]/15 border border-[#30D158]/35 text-[#9FF5B4] font-mono-hud text-[10px] font-medium shrink-0 whitespace-nowrap">
                    Activo
                  </span>
                )}
              </div>
            );
          })}
        </div>
      </section>

      {/* Puntero con el índice */}
      <section data-testid="wand_guide_card" className="flex flex-col gap-2">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-[13px] leading-[18px] font-semibold text-[#F5F5F7]">
            Puntero con el índice
          </h3>
          <span className="text-[11px] leading-[15px] text-[#A8A6A0]">
            En Automático o Solo puntero
          </span>
        </div>

        <div className="grid grid-cols-3 gap-1.5">
          <WandMicroHint title="1 dedo" detail="Mueve el puntero" />
          <WandMicroHint title="2 dedos" detail="Clic rápido" />
          <WandMicroHint title="+ Pulgar (3)" detail="Arrastre y scroll" />
        </div>
      </section>

      {/* Modos */}
      <section data-testid="modes_guide_card" className="flex flex-col gap-2">
        <h3 className="text-[13px] leading-[18px] font-semibold text-[#F5F5F7]">
          Modos
        </h3>
        <div className="rounded-[18px] liquid-glass-subcard px-3.5 py-2.5 flex flex-col divide-y divide-white/[0.08]">
          <ModeGuideRow
            title="Automático"
            detail="Usa los 5 gestos; apunta con el índice para abrir el puntero y vuelve tras 1 s sin apuntar o al abrir la palma."
          />
          <ModeGuideRow
            title="Solo puntero"
            detail="Mantiene el puntero activo siempre que vea tu mano y pausa los 5 gestos."
          />
          <ModeGuideRow
            title="Solo gestos"
            detail="Usa únicamente los 5 gestos rápidos sin mostrar puntero."
          />
          <ModeGuideRow
            title="Usar fuera de la app"
            detail="Mantiene el control activo en ventana flotante al cambiar de pestaña."
          />
        </div>
      </section>
    </div>
  );
}

function ModeGuideRow({ title, detail }: { title: string; detail: string }) {
  return (
    <div className="py-2 first:pt-1 last:pb-1 flex flex-col gap-0.5">
      <p className="text-[12px] leading-[16px] font-semibold text-[#F5F5F7]">{title}</p>
      <p className="text-[11px] leading-[15px] text-[#A8A6A0]">{detail}</p>
    </div>
  );
}

function WandMicroHint({ title, detail }: { title: string; detail: string }) {
  return (
    <div className="rounded-[12px] liquid-glass-subcard px-2 py-2 min-w-0">
      <p className="text-[11px] leading-[14px] font-semibold text-[#F5F5F7]">{title}</p>
      <p className="text-[10px] leading-[13px] text-[#A8A6A0] mt-0.5">{detail}</p>
    </div>
  );
}

function AuthorizationScreenContent({
  hasCameraPermission,
  cameraPermissionState,
  hasNotificationPermission,
  isAccessibilityEnabled,
  handModelState,
  onRequestCamera,
  onToggleAccessibility,
  onRequestNotifications,
  onDownloadHandModel,
  onCancelDownloadHandModel,
}: {
  hasCameraPermission: boolean;
  cameraPermissionState: 'granted' | 'denied' | 'prompt';
  hasNotificationPermission: boolean;
  isAccessibilityEnabled: boolean;
  handModelState: HandModelState;
  onRequestCamera: () => void;
  onToggleAccessibility: (enabled: boolean) => void;
  onRequestNotifications: () => void;
  onDownloadHandModel: () => void;
  onCancelDownloadHandModel: () => void;
}) {
  const hasModelError = handModelState.status === 'error';
  const modelReady = handModelState.status === 'ready';
  const notifBlocked =
    typeof Notification !== 'undefined' && Notification.permission === 'denied';
  const notifUnsupported = typeof Notification === 'undefined';

  return (
    <div data-testid="auth_permissions_card" className="flex flex-col gap-3">
      {/* 1. Permiso de cámara */}
      <div
        data-testid="auth_camera_row"
        className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex items-center gap-3"
        style={{
          borderColor: hasCameraPermission
            ? 'rgba(48, 209, 88, 0.36)'
            : cameraPermissionState === 'denied'
              ? 'rgba(255, 69, 58, 0.45)'
              : 'rgba(255, 179, 64, 0.36)',
        }}
      >
        <div
          className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
            hasCameraPermission
              ? 'bg-[#30D158]/15 border-[#30D158]/35'
              : cameraPermissionState === 'denied'
                ? 'bg-[#FF453A]/15 border-[#FF453A]/35'
                : 'bg-[#FFB340]/14 border-[#FFB340]/35'
          }`}
        >
          <VideocamIcon
            className={`w-[18px] h-[18px] ${
              hasCameraPermission
                ? 'text-[#30D158]'
                : cameraPermissionState === 'denied'
                  ? 'text-[#FF453A]'
                  : 'text-[#FFB340]'
            }`}
            aria-hidden="true"
          />
        </div>
        <div className="flex-1 min-w-0">
          <p className="text-[14px] leading-[19px] font-semibold text-[#F5F5F7]">Cámara</p>
          <p className="text-[12px] leading-[16px] text-[#A8A6A0]">
            {hasCameraPermission
              ? 'Permiso concedido'
              : cameraPermissionState === 'denied'
                ? 'Bloqueada en el navegador'
                : 'Necesaria para ver tu mano'}
          </p>
        </div>
        {hasCameraPermission ? (
          <span
            data-testid="auth_camera_button"
            className="px-3 py-1 rounded-full bg-[#30D158]/15 border border-[#30D158]/35 text-[#9FF5B4] text-[12px] font-semibold whitespace-nowrap shrink-0"
          >
            Permitido
          </span>
        ) : (
          <button
            type="button"
            data-testid="auth_camera_button"
            onClick={onRequestCamera}
            className="min-h-[38px] px-4 py-1.5 rounded-full liquid-btn-pearl text-[12px] font-semibold cursor-pointer whitespace-nowrap shrink-0"
          >
            Permitir
          </button>
        )}
      </div>

      {/* 2. Control en pantalla (selector switch) */}
      <div
        data-testid="auth_accessibility_row"
        className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex items-center gap-3"
        style={{
          borderColor: isAccessibilityEnabled
            ? 'rgba(48, 209, 88, 0.36)'
            : 'rgba(255, 179, 64, 0.36)',
        }}
      >
        <div
          className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
            isAccessibilityEnabled
              ? 'bg-[#30D158]/15 border-[#30D158]/35'
              : 'bg-[#FFB340]/14 border-[#FFB340]/35'
          }`}
        >
          <AccessibilityIcon
            className={`w-[18px] h-[18px] ${
              isAccessibilityEnabled ? 'text-[#30D158]' : 'text-[#FFB340]'
            }`}
            aria-hidden="true"
          />
        </div>
        <div className="flex-1 min-w-0">
          <p className="text-[14px] leading-[19px] font-semibold text-[#F5F5F7]">
            Control en pantalla
          </p>
          <p className="text-[12px] leading-[16px] text-[#A8A6A0]">
            {isAccessibilityEnabled
              ? 'Activo en esta pestaña'
              : 'Permite pulsar, deslizar y controlar acciones'}
          </p>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={isAccessibilityEnabled}
          aria-label="Control en pantalla"
          data-testid="setup_accessibility_button"
          onClick={() => onToggleAccessibility(!isAccessibilityEnabled)}
          className={`relative w-[52px] h-[32px] rounded-full transition-colors shrink-0 cursor-pointer border ${
            isAccessibilityEnabled
              ? 'bg-[#F5F5F7] border-white/85 shadow-[inset_0_1px_0_rgba(255,255,255,0.9),0_0_16px_rgba(255,255,255,0.18)]'
              : 'bg-white/[0.1] border-white/[0.16]'
          }`}
        >
          <span
            className={`absolute top-1/2 -translate-y-1/2 rounded-full transition-all shadow-sm ${
              isAccessibilityEnabled
                ? 'right-1 w-6 h-6 bg-[#09090B]'
                : 'left-1.5 w-4 h-4 bg-[#D6D3CB]'
            }`}
          />
        </button>
      </div>

      {/* 3. Notificaciones */}
      <div
        data-testid="auth_notifications_row"
        className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex items-center gap-3"
        style={{
          borderColor: hasNotificationPermission
            ? 'rgba(48, 209, 88, 0.36)'
            : 'rgba(255, 255, 255, 0.13)',
        }}
      >
        <div
          className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
            hasNotificationPermission
              ? 'bg-[#30D158]/15 border-[#30D158]/35'
              : 'bg-white/[0.06] border-white/[0.14]'
          }`}
        >
          <Bell
            className={`w-[18px] h-[18px] ${
              hasNotificationPermission ? 'text-[#30D158]' : 'text-[#F5F5F7]'
            }`}
            aria-hidden="true"
          />
        </div>
        <div className="flex-1 min-w-0">
          <p className="text-[14px] leading-[19px] font-semibold text-[#F5F5F7]">
            Notificaciones
          </p>
          <p className="text-[12px] leading-[16px] text-[#A8A6A0]">
            {hasNotificationPermission
              ? 'Avisos activos al salir'
              : notifBlocked
                ? 'Bloqueadas en el navegador'
                : notifUnsupported
                  ? 'No disponibles en este navegador'
                  : 'Aviso rápido al usar fuera de la app'}
          </p>
        </div>
        {hasNotificationPermission ? (
          <span
            data-testid="auth_notifications_button"
            className="px-3 py-1 rounded-full bg-[#30D158]/15 border border-[#30D158]/35 text-[#9FF5B4] text-[12px] font-semibold whitespace-nowrap shrink-0"
          >
            Permitido
          </span>
        ) : (
          <button
            type="button"
            data-testid="auth_notifications_button"
            onClick={onRequestNotifications}
            className="min-h-[38px] px-4 py-1.5 rounded-full liquid-btn-glass text-[12px] font-semibold cursor-pointer whitespace-nowrap shrink-0"
          >
            {notifBlocked ? 'Ver ayuda' : 'Permitir'}
          </button>
        )}
      </div>

      {/* 4. Modelo de IA */}
      <div
        data-testid="auth_model_row"
        className="rounded-[18px] liquid-glass-subcard px-4 py-3.5 flex flex-col gap-2"
        style={{
          borderColor: modelReady
            ? 'rgba(48, 209, 88, 0.36)'
            : hasModelError
              ? 'rgba(255, 69, 58, 0.45)'
              : 'rgba(255, 179, 64, 0.36)',
        }}
      >
        <div className="flex items-center gap-3">
          <div
            className={`w-9 h-9 rounded-full flex items-center justify-center shrink-0 border ${
              modelReady
                ? 'bg-[#30D158]/15 border-[#30D158]/35'
                : hasModelError
                  ? 'bg-[#FF453A]/14 border-[#FF453A]/35'
                  : 'bg-white/[0.07] border-white/[0.16]'
            }`}
          >
            <AutoAwesomeIcon
              className={`w-[18px] h-[18px] shrink-0 ${
                modelReady ? 'text-[#30D158]' : hasModelError ? 'text-[#FF453A]' : 'text-[#F5F5F7]'
              }`}
              aria-hidden="true"
            />
          </div>
          <div className="flex-1 min-w-0">
            <p className="text-[14px] leading-[19px] font-semibold text-[#F5F5F7]">
              Modelo de IA
            </p>
            <p
              className={`text-[12px] leading-[16px] truncate ${
                hasModelError ? 'text-[#FF8A80]' : 'text-[#A8A6A0]'
              }`}
            >
              {modelReady
                ? 'Detección de mano lista'
                : handModelState.status === 'downloading'
                  ? `Descargando (${Math.round(handModelState.progress * 100)}%)…`
                  : handModelState.status === 'error'
                    ? handModelState.message
                    : 'Detección de 21 puntos (7,8 MB)'}
            </p>
          </div>
          {modelReady ? (
            <span className="px-3 py-1 rounded-full bg-[#30D158]/15 border border-[#30D158]/35 text-[#9FF5B4] text-[12px] font-semibold whitespace-nowrap shrink-0">
              Listo
            </span>
          ) : handModelState.status === 'downloading' ? (
            <button
              type="button"
              data-testid="cancel_download_21p_button"
              onClick={onCancelDownloadHandModel}
              className="min-h-[38px] px-3 py-1 rounded-full liquid-btn-glass text-[12px] font-medium flex items-center gap-1 shrink-0 cursor-pointer whitespace-nowrap"
            >
              <CloseIcon className="w-3.5 h-3.5" aria-hidden="true" />
              <span>Cancelar</span>
            </button>
          ) : (
            <button
              type="button"
              data-testid="quick_install_21p_button"
              onClick={onDownloadHandModel}
              className="min-h-[38px] px-4 py-1.5 rounded-full liquid-btn-pearl text-[12px] font-semibold shrink-0 cursor-pointer whitespace-nowrap"
            >
              {hasModelError ? 'Reintentar' : 'Descargar'}
            </button>
          )}
        </div>

        {handModelState.status === 'downloading' && (
          <div className="w-full h-[4px] rounded-full bg-white/[0.1] overflow-hidden">
            <div
              className="h-full bg-gradient-to-r from-[#D6D3CB] to-white transition-all duration-150"
              style={{
                width: `${Math.min(100, Math.max(0, handModelState.progress * 100))}%`,
              }}
            />
          </div>
        )}
      </div>
    </div>
  );
}
