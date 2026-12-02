import type { Track } from '@/data/music/types';

export const MIN_POSTER_SONGS = 1;
export const MAX_POSTER_SONGS = 5;

export type PosterAspect = '9:16' | '4:5' | '1:1';
export type PosterLayout = 'floating' | 'bottom-stack' | 'side-rail' | 'editorial';
export type PosterBackdrop = 'obsidian' | 'artwork-blur' | 'midnight-slate' | 'warm-light';

export interface PosterConfig {
  aspect: PosterAspect;
  layout: PosterLayout;
  backdrop: PosterBackdrop;
  zoom: number;
  panX: number; // -1 .. 1
  panY: number; // -1 .. 1
  cardScale: number; // 0.75 .. 1.25
  caption: string;
}

export const DEFAULT_POSTER_CONFIG: PosterConfig = {
  aspect: '9:16',
  layout: 'floating',
  backdrop: 'obsidian',
  zoom: 1,
  panX: 0,
  panY: 0,
  cardScale: 1,
  caption: '',
};

export interface CardSlot {
  x: number;
  y: number;
  width: number;
  height: number;
}

export function posterDimensions(aspect: PosterAspect): { width: number; height: number } {
  if (aspect === '4:5') return { width: 1080, height: 1350 };
  if (aspect === '1:1') return { width: 1080, height: 1080 };
  return { width: 1080, height: 1920 };
}

export function canAddPosterSong(current: readonly Track[], candidateId: string): { ok: boolean; reason?: string } {
  if (current.length >= MAX_POSTER_SONGS) {
    return { ok: false, reason: `Poster Studio supports up to ${MAX_POSTER_SONGS} songs per poster.` };
  }
  if (current.some((t) => t.videoId === candidateId)) {
    return { ok: false, reason: 'This song is already selected on the poster.' };
  }
  return { ok: true };
}

export function computeCardSlots(
  count: number,
  width: number,
  height: number,
  layout: PosterLayout,
  cardScale: number,
): CardSlot[] {
  const safeCount = Math.max(0, Math.min(MAX_POSTER_SONGS, count));
  if (safeCount === 0) return [];
  const scale = Math.min(1.25, Math.max(0.75, cardScale));

  if (layout === 'bottom-stack') {
    const cardW = Math.round(Math.min(width - 96, 920 * scale));
    const cardH = Math.round(92 * scale);
    const gap = Math.round(14 * scale);
    const totalH = safeCount * cardH + (safeCount - 1) * gap;
    const startY = height - totalH - 64;
    const x = Math.round((width - cardW) / 2);
    return Array.from({ length: safeCount }, (_, i) => ({
      x,
      y: startY + i * (cardH + gap),
      width: cardW,
      height: cardH,
    }));
  }

  if (layout === 'side-rail') {
    const cardW = Math.round(460 * scale);
    const cardH = Math.round(88 * scale);
    const gap = Math.round(16 * scale);
    const startY = Math.round(height - 76 - (safeCount * cardH + (safeCount - 1) * gap));
    return Array.from({ length: safeCount }, (_, i) => ({
      x: width - cardW - 44,
      y: Math.max(120, startY + i * (cardH + gap)),
      width: cardW,
      height: cardH,
    }));
  }

  if (layout === 'editorial') {
    const cardW = Math.round(Math.min(width - 112, 860 * scale));
    const cardH = Math.round(94 * scale);
    const gap = Math.round(16 * scale);
    const topBandY = Math.round(height * 0.56);
    const x = Math.round((width - cardW) / 2);
    return Array.from({ length: safeCount }, (_, i) => ({
      x,
      y: Math.min(height - cardH - 48, topBandY + i * (cardH + gap)),
      width: cardW,
      height: cardH,
    }));
  }

  // 'floating': adapt placement organically by 1..5 count around hero framing
  const cardW = Math.round((safeCount === 1 ? 640 : 454) * scale);
  const cardH = Math.round(94 * scale);
  const padX = 48;
  const presets: Record<number, Array<[number, number]>> = {
    1: [[Math.round((width - cardW) / 2), height - cardH - 88]],
    2: [
      [padX, Math.round(height * 0.16)],
      [width - cardW - padX, height - cardH - 88],
    ],
    3: [
      [padX, Math.round(height * 0.13)],
      [width - cardW - padX, Math.round(height * 0.54)],
      [padX, height - cardH - 84],
    ],
    4: [
      [padX, Math.round(height * 0.12)],
      [width - cardW - padX, Math.round(height * 0.25)],
      [padX, height - cardH * 2 - 112],
      [width - cardW - padX, height - cardH - 80],
    ],
    5: [
      [padX, Math.round(height * 0.11)],
      [width - cardW - padX, Math.round(height * 0.23)],
      [padX, Math.round(height * 0.55)],
      [width - cardW - padX, height - cardH * 2 - 112],
      [padX, height - cardH - 80],
    ],
  };

  return (presets[safeCount] ?? presets[1]!).map(([x, y]) => ({
    x: Math.max(24, Math.min(width - cardW - 24, x)),
    y: Math.max(96, Math.min(height - cardH - 36, y)),
    width: cardW,
    height: cardH,
  }));
}

function drawRoundedRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
): void {
  const radius = Math.min(r, w / 2, h / 2);
  ctx.beginPath();
  ctx.moveTo(x + radius, y);
  ctx.arcTo(x + w, y, x + w, y + h, radius);
  ctx.arcTo(x + w, y + h, x, y + h, radius);
  ctx.arcTo(x, y + h, x, y, radius);
  ctx.arcTo(x, y, x + w, y, radius);
  ctx.closePath();
}

function truncateCanvasText(ctx: CanvasRenderingContext2D, text: string, maxWidth: number): string {
  if (ctx.measureText(text).width <= maxWidth) return text;
  let clipped = text;
  while (clipped.length > 1 && ctx.measureText(`${clipped}...`).width > maxWidth) {
    clipped = clipped.slice(0, -1);
  }
  return `${clipped}...`;
}

async function loadImageSafe(url: string): Promise<HTMLImageElement | null> {
  return new Promise((resolve) => {
    const img = new Image();
    if (!url.startsWith('data:') && !url.startsWith('blob:')) {
      img.crossOrigin = 'anonymous';
    }
    img.onload = () => resolve(img);
    img.onerror = () => resolve(null);
    img.src = url;
  });
}

export async function renderPosterToCanvas(
  canvas: HTMLCanvasElement,
  heroImageUrl: string,
  tracks: readonly Track[],
  cfg: PosterConfig,
): Promise<void> {
  const { width, height } = posterDimensions(cfg.aspect);
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Canvas 2D context unavailable.');

  const heroImg = await loadImageSafe(heroImageUrl);
  if (!heroImg) throw new Error('Selected image could not be decoded.');

  const isLightBackdrop = cfg.backdrop === 'warm-light';
  const bgColors: Record<PosterBackdrop, [string, string]> = {
    obsidian: ['#0f0f13', '#191922'],
    'artwork-blur': ['#13131b', '#20222f'],
    'midnight-slate': ['#111827', '#1e293b'],
    'warm-light': ['#eef1f6', '#ffffff'],
  };
  const [c1, c2] = bgColors[cfg.backdrop];
  const bgGrad = ctx.createLinearGradient(0, 0, 0, height);
  bgGrad.addColorStop(0, c1);
  bgGrad.addColorStop(1, c2);
  ctx.fillStyle = bgGrad;
  ctx.fillRect(0, 0, width, height);

  if (cfg.backdrop === 'artwork-blur') {
    ctx.save();
    ctx.filter = 'blur(42px) saturate(140%)';
    ctx.globalAlpha = 0.55;
    ctx.drawImage(heroImg, -60, -60, width + 120, height + 120);
    ctx.restore();
    ctx.fillStyle = 'rgba(10, 12, 18, 0.45)';
    ctx.fillRect(0, 0, width, height);
  }

  // Primary user image region (takes center stage)
  const heroPadX = cfg.layout === 'side-rail' ? 40 : 48;
  const heroTop = 104;
  const heroW = cfg.layout === 'side-rail' ? Math.round(width * 0.56) : width - heroPadX * 2;
  const heroH =
    cfg.layout === 'editorial'
      ? Math.round(height * 0.43)
      : cfg.layout === 'bottom-stack'
        ? Math.max(360, height - heroTop - Math.min(tracks.length, 5) * 108 - 110)
        : height - 240;

  ctx.save();
  drawRoundedRect(ctx, heroPadX, heroTop, heroW, heroH, 34);
  ctx.clip();

  const imgRatio = heroImg.naturalWidth / Math.max(1, heroImg.naturalHeight);
  const boxRatio = heroW / Math.max(1, heroH);
  let drawW = heroW;
  let drawH = heroH;
  if (imgRatio > boxRatio) {
    drawH = heroH * cfg.zoom;
    drawW = drawH * imgRatio;
  } else {
    drawW = heroW * cfg.zoom;
    drawH = drawW / imgRatio;
  }
  const slackX = Math.max(0, (drawW - heroW) / 2);
  const slackY = Math.max(0, (drawH - heroH) / 2);
  const drawX = heroPadX + (heroW - drawW) / 2 + cfg.panX * slackX;
  const drawY = heroTop + (heroH - drawH) / 2 + cfg.panY * slackY;
  ctx.drawImage(heroImg, drawX, drawY, drawW, drawH);

  // Subtle top/bottom gradient scrim so floating cards keep clear contrast over bright photos
  const overlayGrad = ctx.createLinearGradient(0, heroTop, 0, heroTop + heroH);
  overlayGrad.addColorStop(0, 'rgba(0,0,0,0.22)');
  overlayGrad.addColorStop(0.45, 'rgba(0,0,0,0.02)');
  overlayGrad.addColorStop(1, 'rgba(0,0,0,0.52)');
  ctx.fillStyle = overlayGrad;
  ctx.fillRect(heroPadX, heroTop, heroW, heroH);
  ctx.restore();

  // Header brand mark (restrained)
  ctx.save();
  ctx.fillStyle = isLightBackdrop ? 'rgba(18, 18, 22, 0.88)' : 'rgba(255, 255, 255, 0.92)';
  ctx.font = '700 26px "DM Sans", system-ui, sans-serif';
  ctx.fillText('MRX MUSIC', 48, 66);
  if (cfg.caption.trim()) {
    ctx.fillStyle = isLightBackdrop ? 'rgba(18, 18, 22, 0.64)' : 'rgba(255, 255, 255, 0.70)';
    ctx.font = '500 22px "DM Sans", system-ui, sans-serif';
    ctx.textAlign = 'right';
    ctx.fillText(truncateCanvasText(ctx, cfg.caption.trim(), 520), width - 48, 66);
  }
  ctx.restore();

  // Load track artwork best-effort
  const slots = computeCardSlots(tracks.length, width, height, cfg.layout, cfg.cardScale);
  const cardArts = await Promise.all(
    tracks.slice(0, slots.length).map((t) => (t.thumbnail ? loadImageSafe(t.thumbnail) : Promise.resolve(null))),
  );

  for (let i = 0; i < slots.length; i++) {
    const slot = slots[i]!;
    const track = tracks[i]!;
    const art = cardArts[i];

    ctx.save();
    ctx.shadowColor = 'rgba(0, 0, 0, 0.34)';
    ctx.shadowBlur = 28;
    ctx.shadowOffsetY = 12;
    drawRoundedRect(ctx, slot.x, slot.y, slot.width, slot.height, 22);
    ctx.fillStyle = isLightBackdrop ? 'rgba(255, 255, 255, 0.84)' : 'rgba(24, 25, 32, 0.78)';
    ctx.fill();
    ctx.restore();

    ctx.save();
    drawRoundedRect(ctx, slot.x, slot.y, slot.width, slot.height, 22);
    ctx.lineWidth = 1.2;
    ctx.strokeStyle = isLightBackdrop ? 'rgba(0, 0, 0, 0.12)' : 'rgba(255, 255, 255, 0.22)';
    ctx.stroke();

    const artSize = Math.round(slot.height - 20);
    const artX = slot.x + 12;
    const artY = slot.y + 10;
    drawRoundedRect(ctx, artX, artY, artSize, artSize, 14);
    ctx.save();
    ctx.clip();
    if (art) {
      ctx.drawImage(art, artX, artY, artSize, artSize);
    } else {
      ctx.fillStyle = '#d60017';
      ctx.fillRect(artX, artY, artSize, artSize);
      ctx.fillStyle = '#ffffff';
      ctx.font = `700 ${Math.round(artSize * 0.42)}px "DM Sans", system-ui, sans-serif`;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillText(track.title.slice(0, 1).toUpperCase() || 'M', artX + artSize / 2, artY + artSize / 2);
    }
    ctx.restore();

    const textX = artX + artSize + 14;
    const playGlyphReserve = 48;
    const maxTextW = Math.max(80, slot.x + slot.width - textX - playGlyphReserve - 12);

    ctx.fillStyle = isLightBackdrop ? '#111115' : '#f7f7fa';
    ctx.font = `700 ${Math.round(19 * Math.min(1.15, cfg.cardScale))}px "DM Sans", system-ui, sans-serif`;
    ctx.fillText(truncateCanvasText(ctx, track.title, maxTextW), textX, slot.y + slot.height * 0.41);

    ctx.fillStyle = isLightBackdrop ? '#4a4a55' : '#b8bac4';
    ctx.font = `500 ${Math.round(15 * Math.min(1.15, cfg.cardScale))}px "DM Sans", system-ui, sans-serif`;
    const artistLabel = track.artists.map((a) => a.name).join(', ') || 'Unknown Artist';
    ctx.fillText(truncateCanvasText(ctx, artistLabel, maxTextW), textX, slot.y + slot.height * 0.68);

    // Subtle playback scrubber accent bar inside card
    const barY = slot.y + slot.height - 11;
    const barW = maxTextW;
    ctx.fillStyle = isLightBackdrop ? 'rgba(0,0,0,0.12)' : 'rgba(255,255,255,0.16)';
    ctx.fillRect(textX, barY, barW, 3);
    ctx.fillStyle = '#fa233b';
    ctx.fillRect(textX, barY, Math.round(barW * 0.45), 3);

    // Play circle affordance on right edge of card
    const cx = slot.x + slot.width - 28;
    const cy = slot.y + slot.height / 2;
    ctx.fillStyle = isLightBackdrop ? 'rgba(0,0,0,0.08)' : 'rgba(255,255,255,0.14)';
    ctx.beginPath();
    ctx.arc(cx, cy, 15, 0, Math.PI * 2);
    ctx.fill();
    ctx.fillStyle = isLightBackdrop ? '#111115' : '#ffffff';
    ctx.beginPath();
    ctx.moveTo(cx - 4, cy - 6);
    ctx.lineTo(cx + 7, cy);
    ctx.lineTo(cx - 4, cy + 6);
    ctx.closePath();
    ctx.fill();

    ctx.restore();
  }
}
