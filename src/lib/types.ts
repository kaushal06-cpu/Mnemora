export type ContentType =
  | 'photo'
  | 'screenshot'
  | 'meme'
  | 'document'
  | 'receipt'
  | 'id_card'
  | 'art'
  | 'product'
  | 'map'
  | 'chat'
  | 'code'
  | 'chart'
  | 'search'
  | 'page';

export type CaptureMethod =
  | 'usage_stats'
  | 'accessibility_ocr'
  | 'media_store'
  | 'share_target'
  | 'manual_import'
  | 'screen_snapshot';

export type AppName =
  | 'Gallery'
  | 'Google Photos'
  | 'Chrome'
  | 'Google'
  | 'Instagram'
  | 'Telegram'
  | 'Reddit'
  | 'X'
  | 'Pinterest'
  | 'YouTube'
  | 'WhatsApp'
  | 'Files'
  | 'Notes'
  | 'Other';

export interface LayerProvenance {
  layer: string;
  label: string;
  confidence: number; // 0..1
  modelVersion: string;
}

export interface MemoryEvent {
  id: string;
  startTime: string; // ISO string
  endTime: string; // ISO string
  timezone: string; // e.g. 'America/Los_Angeles'
  app: AppName;
  screenTitle: string;
  folder?: string;
  accountOrChat?: string;
  urlOrDeepLink?: string;
  filePath?: string;
  visibleText: string;
  thumbnail?: string; // URL path, data URL, or empty for procedural card
  visualKind?: 'image' | 'search' | 'document' | 'receipt' | 'code' | 'chart' | 'chat';
  visualMeta?: Record<string, string>;
  captureMethod: CaptureMethod;
  confidence: number; // 0..1 overall confidence
  imageId?: string;
  sessionId: string;
  contentType: ContentType;
  categoryPath: string[]; // e.g. ['Nature', 'Botany', 'Fern']
  tags: string[];
  caption: string;
  mood?: string;
  colors: string[];
  setting?: string;
  purpose?: string;
  layerProvenance: LayerProvenance[];
  modelVersion: string;
  needsReview: boolean;
  reviewReason?: string;
  faceGroupIds: string[];
  unfinished?: {
    state: 'open_page' | 'draft' | 'half_read';
    progressLabel: string;
  };
  searchQuery?: string;
  linkedFromEventId?: string; // e.g. searched then opened
  isSample?: boolean;
  isCurrent?: boolean;
  isPrevious?: boolean;
  hasPromptInjectionSample?: boolean;
}

export interface UniqueImage {
  id: string;
  sha256: string;
  dhash: string; // 16 hex chars (64-bit)
  width: number;
  height: number;
  mimeType: string;
  thumbnail: string;
  dominantColors: string[];
  sightingIds: string[]; // ordered chronologically
  fileName?: string;
  sizeBytes: number;
}

export interface FaceGroup {
  id: string;
  label: string;
  confirmed: boolean;
  unsure: boolean;
  eventIds: string[];
  similarityMargin: number; // min gap to next closest cluster
  modelVersion: string;
}

export interface ProposedCategory {
  id: string;
  path: string[];
  clusterSize: number;
  eventIds: string[];
  reason: string;
  status: 'pending' | 'accepted' | 'dismissed';
}

export interface CorrectionRule {
  id: string;
  createdAt: string;
  matchApp?: AppName;
  matchKeyword?: string;
  matchFromType?: ContentType;
  targetType?: ContentType;
  targetCategoryPath?: string[];
  targetFolder?: string;
  appliedCount: number;
}

export interface CaptureGap {
  id: string;
  startTime: string;
  endTime: string;
  reason: 'user_paused' | 'excluded_app' | 'secure_screen' | 'battery_saver';
  label: string;
}

export interface ExclusionRule {
  id: string;
  kind: 'app' | 'site';
  pattern: string;
  category: 'banking' | 'password_manager' | 'authenticator' | 'incognito' | 'custom';
  lockedDefault: boolean;
  enabled: boolean;
}

export interface Session {
  id: string;
  startTime: string;
  endTime: string;
  primaryApp: AppName;
  title: string;
  eventIds: string[];
}

export type RetentionPolicy = 30 | 90 | 365 | 'never';

export type LogoVariant = 'ribbon' | 'folded' | 'aperture';

export type GraphNodeType =
  | 'image'
  | 'app'
  | 'page'
  | 'person'
  | 'account'
  | 'folder'
  | 'search'
  | 'file'
  | 'topic'
  | 'session';

export type GraphLinkType =
  | 'seen_in'
  | 'same_image'
  | 'similar_image'
  | 'same_person'
  | 'same_topic'
  | 'searched_then_opened'
  | 'saved_to';

export interface GraphNode {
  id: string;
  type: GraphNodeType;
  label: string;
  subtitle?: string;
  thumbnail?: string;
  timestamp?: string;
  eventId?: string;
  imageId?: string;
  degree: number;
}

export interface GraphLink {
  id: string;
  source: string;
  target: string;
  type: GraphLinkType;
  label: string;
  reason: string;
  evidence: string;
  confidence: number;
  timestamp?: string;
}

export interface StructuredQuery {
  raw: string;
  timeLabel?: string;
  startTime?: string;
  endTime?: string;
  contentTypes: ContentType[];
  apps: AppName[];
  folder?: string;
  person?: string;
  topic?: string;
  freeText: string[];
  returnAll: boolean;
  intent:
    | 'all_list'
    | 'first_seen'
    | 'unfinished'
    | 'now_context'
    | 'recent_created'
    | 'search_history'
    | 'general';
}

export interface AskResult {
  query: StructuredQuery;
  answer: string;
  mode: 'local' | 'cloud_synthesis';
  totalMatches: number;
  events: MemoryEvent[];
  sightingTrail?: { event: MemoryEvent; order: number; isFirstSeen: boolean }[];
  gaps: CaptureGap[];
  hasNoRecords: boolean;
  error?: string;
}

export interface VaultState {
  events: MemoryEvent[];
  images: UniqueImage[];
  faceGroups: FaceGroup[];
  proposedCategories: ProposedCategory[];
  correctionRules: CorrectionRule[];
  captureGaps: CaptureGap[];
  exclusions: ExclusionRule[];
  capturing: boolean;
  lastPausedAt?: string;
  retentionDays: RetentionPolicy;
  storageLimitMb: number;
  appLockEnabled: boolean;
  cloudSynthesisEnabled: boolean;
  onboardingComplete: boolean;
  logoVariant: LogoVariant;
  permissions: {
    usageAccess: boolean;
    screenReading: boolean;
    mediaIndex: boolean;
    notifications: boolean;
  };
  sampleDataActive: boolean;
}
