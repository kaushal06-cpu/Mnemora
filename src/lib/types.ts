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

export type DyeColor = 'madder' | 'weld' | 'woad' | 'verdigris';

export interface LayerProvenance {
  layer: string;
  label: string;
  confidence: number;
  modelVersion: string;
}

export interface MemoryEvent {
  id: string;
  startTime: string;
  endTime: string;
  timezone: string;
  app: AppName;
  screenTitle: string;
  folder?: string;
  accountOrChat?: string;
  urlOrDeepLink?: string;
  filePath?: string;
  visibleText: string;
  thumbnail?: string;
  visualKind?: 'image' | 'search' | 'document' | 'receipt' | 'code' | 'chart' | 'chat';
  visualMeta?: Record<string, string>;
  captureMethod: CaptureMethod;
  confidence: number;
  imageId?: string;
  sessionId: string;
  contentType: ContentType;
  categoryPath: string[];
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
  linkedFromEventId?: string;
  sourceOrigin?: 'live' | 'imported' | 'shared';
  isHeirloom?: boolean;
  hasPromptInjectionSample?: boolean;
}

export interface UniqueImage {
  id: string;
  sha256: string;
  dhash: string;
  width: number;
  height: number;
  mimeType: string;
  thumbnail: string;
  dominantColors: string[];
  sightingIds: string[];
  fileName?: string;
  sizeBytes: number;
}

export interface FaceGroup {
  id: string;
  label: string;
  confirmed: boolean;
  unsure: boolean;
  eventIds: string[];
  similarityMargin: number;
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

export type RetentionPolicy = 30 | 90 | 365 | 'never';

export type LogoStudy = 'finger_knot' | 'double_loop' | 'loose_tie';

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
  id: string;
  createdAt: string;
  query: StructuredQuery;
  answer: string;
  mode: 'local';
  totalMatches: number;
  events: MemoryEvent[];
  sightingTrail?: { event: MemoryEvent; order: number; isFirstSeen: boolean }[];
  gaps: CaptureGap[];
  hasNoRecords: boolean;
}

export interface VaultState {
  events: MemoryEvent[];
  images: UniqueImage[];
  faceGroups: FaceGroup[];
  proposedCategories: ProposedCategory[];
  correctionRules: CorrectionRule[];
  captureGaps: CaptureGap[];
  exclusions: ExclusionRule[];
  askHistory: AskResult[];
  askDraft: string;
  retentionDays: RetentionPolicy;
  logoStudy: LogoStudy;
}

export function dyeForApp(app: AppName): DyeColor {
  switch (app) {
    case 'Gallery':
    case 'Google Photos':
    case 'Pinterest':
      return 'madder';
    case 'Chrome':
    case 'Google':
    case 'Reddit':
      return 'woad';
    case 'Telegram':
    case 'WhatsApp':
    case 'Notes':
      return 'verdigris';
    default:
      return 'weld';
  }
}

export function patternLabelForDye(dye: DyeColor): string {
  switch (dye) {
    case 'madder':
      return 'diagonal weave';
    case 'weld':
      return 'vertical dash';
    case 'woad':
      return 'cross-hatch';
    case 'verdigris':
      return 'horizontal stitch';
  }
}
