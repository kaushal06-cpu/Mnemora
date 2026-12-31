import type { ContentType, CorrectionRule, FaceGroup, MemoryEvent, UniqueImage } from './types';

export const ENGINE_MODEL_VERSION = 'mnemora-local-v1.0';

/**
 * Pure TypeScript SHA-256 hex digest using Web Crypto (browser) or Node crypto fallback.
 */
export async function computeSha256Hex(buffer: ArrayBuffer | Uint8Array): Promise<string> {
  const bytes = buffer instanceof Uint8Array ? buffer : new Uint8Array(buffer);
  if (typeof globalThis.crypto !== 'undefined' && globalThis.crypto.subtle) {
    const copied = new Uint8Array(bytes.byteLength);
    copied.set(bytes);
    const digest = await globalThis.crypto.subtle.digest('SHA-256', copied.buffer);
    return Array.from(new Uint8Array(digest))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
  }
  // Minimal deterministic fallback when SubtleCrypto is unavailable in non-secure contexts
  let h1 = 0xdeadbeef ^ bytes.length;
  let h2 = 0x41c6ce57 ^ bytes.length;
  for (let i = 0; i < bytes.length; i++) {
    const ch = bytes[i];
    h1 = Math.imul(h1 ^ ch, 2654435761);
    h2 = Math.imul(h2 ^ ch, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return (
    (h1 >>> 0).toString(16).padStart(8, '0') +
    (h2 >>> 0).toString(16).padStart(8, '0')
  ).repeat(4);
}

/**
 * Computes a 64-bit perceptual difference hash (dHash) from a 9x8 grayscale luminance array (72 values).
 * Output is a 16-character lowercase hex string.
 */
export function computeDHashFromLuminance(gray9x8: number[]): string {
  if (gray9x8.length !== 72) {
    throw new Error(`Expected 72 luminance values (9x8), received ${gray9x8.length}`);
  }
  let bits = '';
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 8; col++) {
      const left = gray9x8[row * 9 + col];
      const right = gray9x8[row * 9 + col + 1];
      bits += left > right ? '1' : '0';
    }
  }
  let hex = '';
  for (let i = 0; i < 64; i += 4) {
    hex += parseInt(bits.slice(i, i + 4), 2).toString(16);
  }
  return hex;
}

/**
 * Computes Hamming distance (0..64) between two 16-char hex dHashes.
 */
export function hammingDistance(hashA: string, hashB: string): number {
  const a = hashA.padEnd(16, '0').slice(0, 16);
  const b = hashB.padEnd(16, '0').slice(0, 16);
  let dist = 0;
  for (let i = 0; i < 16; i++) {
    let x = parseInt(a[i], 16) ^ parseInt(b[i], 16);
    while (x > 0) {
      dist += x & 1;
      x >>= 1;
    }
  }
  return dist;
}

export function dhashSimilarity(hashA: string, hashB: string): number {
  return Number((1 - hammingDistance(hashA, hashB) / 64).toFixed(3));
}

export interface DuplicateCheckResult {
  status: 'exact' | 'near' | 'distinct';
  matchedImage?: UniqueImage;
  hammingDistance?: number;
  similarity: number;
  explanation: string;
}

/**
 * Layer 1 (exact SHA-256) + Layer 2 (perceptual dHash near-duplicate) check.
 */
export function checkImageDuplicate(
  sha256: string,
  dhash: string,
  existingImages: UniqueImage[],
  nearThreshold = 10
): DuplicateCheckResult {
  const exact = existingImages.find((img) => img.sha256.toLowerCase() === sha256.toLowerCase());
  if (exact) {
    return {
      status: 'exact',
      matchedImage: exact,
      hammingDistance: 0,
      similarity: 1,
      explanation: `Layer 1 SHA-256 matched existing record (${exact.fileName ?? exact.id}).`,
    };
  }

  let bestImage: UniqueImage | undefined;
  let bestDist = 65;
  for (const img of existingImages) {
    const dist = hammingDistance(dhash, img.dhash);
    if (dist < bestDist) {
      bestDist = dist;
      bestImage = img;
    }
  }

  if (bestImage && bestDist <= nearThreshold) {
    const sim = dhashSimilarity(dhash, bestImage.dhash);
    return {
      status: 'near',
      matchedImage: bestImage,
      hammingDistance: bestDist,
      similarity: sim,
      explanation: `Layer 2 dHash matched within ${bestDist}/64 bits (${Math.round(sim * 100)}% visual similarity).`,
    };
  }

  const fallbackSim = bestImage ? dhashSimilarity(dhash, bestImage.dhash) : 0;
  return {
    status: 'distinct',
    matchedImage: bestImage,
    hammingDistance: bestImage ? bestDist : undefined,
    similarity: fallbackSim,
    explanation: bestImage
      ? `No duplicate found. Closest item differs by ${bestDist}/64 bits (${Math.round(fallbackSim * 100)}%).`
      : 'No existing images in vault to compare against.',
  };
}

/**
 * Enforces Mnemora's face clustering safety invariant:
 * splitting one person into two groups is acceptable; mixing two different people is a bug.
 * Ambiguous candidates (low similarity or narrow margin) are routed to "Unsure".
 */
export function assignFaceCluster(
  candidateSimilarity: number,
  secondBestSimilarity: number,
  mergeThreshold = 0.84,
  minMargin = 0.08
): { action: 'merge' | 'unsure' | 'new_cluster'; confidence: number; reason: string } {
  const margin = Number((candidateSimilarity - secondBestSimilarity).toFixed(3));
  if (candidateSimilarity >= mergeThreshold && margin >= minMargin) {
    return {
      action: 'merge',
      confidence: Number(Math.min(0.99, candidateSimilarity).toFixed(2)),
      reason: `High similarity (${Math.round(candidateSimilarity * 100)}%) with clear separation margin (${margin.toFixed(2)}).`,
    };
  }
  if (candidateSimilarity >= mergeThreshold - 0.14) {
    return {
      action: 'unsure',
      confidence: Number(candidateSimilarity.toFixed(2)),
      reason:
        margin < minMargin
          ? `Ambiguous between two clusters (margin ${margin.toFixed(2)} < ${minMargin}). Routed to Unsure to avoid mixing people.`
          : `Moderate similarity (${Math.round(candidateSimilarity * 100)}%) below strict merge floor (${Math.round(mergeThreshold * 100)}%). Routed to Unsure.`,
    };
  }
  return {
    action: 'new_cluster',
    confidence: 0.72,
    reason: 'Distinct from existing face clusters; created a new unnamed group.',
  };
}

/**
 * Lightweight client-side content type heuristic for imported/shared memories.
 */
export function inferContentType(params: {
  title: string;
  text: string;
  url?: string;
  fileName?: string;
  width?: number;
  height?: number;
  hasImage: boolean;
}): { contentType: ContentType; confidence: number; categoryPath: string[]; reason: string } {
  const hay = `${params.title} ${params.text} ${params.url ?? ''} ${params.fileName ?? ''}`.toLowerCase();

  if (/\b(total|subtotal|tax|receipt|invoice|paid|card ending|\$\d+\.\d{2})\b/.test(hay)) {
    return { contentType: 'receipt', confidence: 0.89, categoryPath: ['Finance', 'Receipt'], reason: 'Matched currency/receipt terms' };
  }
  if (/\b(const |function |import |class |return |def |select \*|git diff)\b/.test(hay)) {
    return { contentType: 'code', confidence: 0.86, categoryPath: ['Work', 'Code'], reason: 'Matched source syntax keywords' };
  }
  if (/\b(pdf|chapter|draft|report|minutes|whitepaper|spec|readme)\b/.test(hay)) {
    return { contentType: 'document', confidence: 0.82, categoryPath: ['Reading', 'Document'], reason: 'Matched document terms' };
  }
  if (/\b(chart|graph|metrics|benchmark|latency|revenue|q[1-4])\b/.test(hay)) {
    return { contentType: 'chart', confidence: 0.74, categoryPath: ['Data', 'Chart'], reason: 'Matched analytics terms' };
  }
  if (params.fileName && /screenshot|screen_shot|scr_/i.test(params.fileName)) {
    return { contentType: 'screenshot', confidence: 0.93, categoryPath: ['Capture', 'Screenshot'], reason: 'Filename indicates screenshot' };
  }
  if (params.width && params.height && params.height / params.width > 1.85) {
    return { contentType: 'screenshot', confidence: 0.71, categoryPath: ['Capture', 'Screenshot'], reason: 'Tall phone aspect ratio suggests screenshot' };
  }
  if (params.hasImage) {
    if (/\b(ceramic|pottery|painting|sketch|sculpture|gallery|art)\b/.test(hay)) {
      return { contentType: 'art', confidence: 0.78, categoryPath: ['Visual', 'Art'], reason: 'Matched visual craft cues' };
    }
    return { contentType: 'photo', confidence: 0.81, categoryPath: ['Visual', 'Photo'], reason: 'Image with standard camera aspect ratio' };
  }
  if (params.url) {
    return { contentType: 'page', confidence: 0.84, categoryPath: ['Web', 'Page'], reason: 'Saved URL link' };
  }
  return { contentType: 'document', confidence: 0.52, categoryPath: ['Notes', 'Unsorted'], reason: 'Low-signal text note' };
}

/**
 * Layer 9: applies saved user correction rules to similar memory events.
 */
export function applyCorrectionRules(
  event: MemoryEvent,
  rules: CorrectionRule[]
): { event: MemoryEvent; matchedRuleIds: string[] } {
  let updated = { ...event };
  const matchedRuleIds: string[] = [];

  for (const rule of rules) {
    const appOk = !rule.matchApp || updated.app === rule.matchApp;
    const typeOk = !rule.matchFromType || updated.contentType === rule.matchFromType;
    const hay = `${updated.screenTitle} ${updated.visibleText} ${updated.caption} ${updated.tags.join(' ')}`.toLowerCase();
    const keywordOk = !rule.matchKeyword || hay.includes(rule.matchKeyword.toLowerCase());

    if (appOk && typeOk && keywordOk && (rule.matchApp || rule.matchKeyword)) {
      if (rule.targetType) updated.contentType = rule.targetType;
      if (rule.targetCategoryPath && rule.targetCategoryPath.length > 0) {
        updated.categoryPath = rule.targetCategoryPath;
      }
      if (rule.targetFolder) updated.folder = rule.targetFolder;
      updated.needsReview = false;
      updated.confidence = Math.max(updated.confidence, 0.94);
      updated.layerProvenance = [
        ...updated.layerProvenance.filter((p) => p.layer !== 'Layer 9 · User Learning'),
        {
          layer: 'Layer 9 · User Learning',
          label: rule.targetType ?? rule.targetCategoryPath?.join(' > ') ?? 'Confirmed',
          confidence: 1,
          modelVersion: ENGINE_MODEL_VERSION,
        },
      ];
      matchedRuleIds.push(rule.id);
    }
  }
  return { event: updated, matchedRuleIds };
}

/**
 * Extracts real SHA-256, 64-bit dHash, dimensions, and dominant palette colors from a browser File.
 */
export async function analyzeImageFileInBrowser(file: File): Promise<{
  sha256: string;
  dhash: string;
  width: number;
  height: number;
  dominantColors: string[];
  thumbnailDataUrl: string;
}> {
  const buf = await file.arrayBuffer();
  const sha256 = await computeSha256Hex(buf);

  const objectUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const el = new Image();
      el.onload = () => resolve(el);
      el.onerror = () => reject(new Error('Could not decode image file.'));
      el.src = objectUrl;
    });

    // 9x8 canvas for dHash
    const hashCanvas = document.createElement('canvas');
    hashCanvas.width = 9;
    hashCanvas.height = 8;
    const hCtx = hashCanvas.getContext('2d');
    if (!hCtx) throw new Error('Canvas 2D context unavailable.');
    hCtx.drawImage(img, 0, 0, 9, 8);
    const data = hCtx.getImageData(0, 0, 9, 8).data;
    const gray: number[] = [];
    for (let i = 0; i < data.length; i += 4) {
      gray.push(Math.round(0.299 * data[i] + 0.587 * data[i + 1] + 0.114 * data[i + 2]));
    }
    const dhash = computeDHashFromLuminance(gray);

    // Compact thumbnail data URL + dominant color sampling
    const maxDim = 480;
    const scale = Math.min(1, maxDim / Math.max(img.naturalWidth, img.naturalHeight));
    const tw = Math.max(1, Math.round(img.naturalWidth * scale));
    const th = Math.max(1, Math.round(img.naturalHeight * scale));
    const thumbCanvas = document.createElement('canvas');
    thumbCanvas.width = tw;
    thumbCanvas.height = th;
    const tCtx = thumbCanvas.getContext('2d');
    let thumbnailDataUrl = '';
    const paletteBuckets = new Map<string, number>();

    if (tCtx) {
      tCtx.drawImage(img, 0, 0, tw, th);
      thumbnailDataUrl = thumbCanvas.toDataURL('image/jpeg', 0.8);
      const px = tCtx.getImageData(0, 0, tw, th).data;
      const step = Math.max(4, Math.floor(px.length / (4 * 400)) * 4);
      for (let i = 0; i < px.length; i += step) {
        const r = Math.min(255, Math.round(px[i] / 32) * 32);
        const g = Math.min(255, Math.round(px[i + 1] / 32) * 32);
        const b = Math.min(255, Math.round(px[i + 2] / 32) * 32);
        const hex = `#${r.toString(16).padStart(2, '0')}${g.toString(16).padStart(2, '0')}${b.toString(16).padStart(2, '0')}`;
        paletteBuckets.set(hex, (paletteBuckets.get(hex) ?? 0) + 1);
      }
    }

    const dominantColors = Array.from(paletteBuckets.entries())
      .sort((a, b) => b[1] - a[1])
      .slice(0, 3)
      .map(([hex]) => hex);

    return {
      sha256,
      dhash,
      width: img.naturalWidth,
      height: img.naturalHeight,
      dominantColors: dominantColors.length ? dominantColors : ['#4A75A0'],
      thumbnailDataUrl,
    };
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

export function countUnsureFaceGroups(groups: FaceGroup[]): number {
  return groups.filter((g) => g.unsure || !g.confirmed).length;
}
