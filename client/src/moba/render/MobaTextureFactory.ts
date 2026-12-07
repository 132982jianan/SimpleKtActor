// 高精度 2048x2048 风格化手绘 MOBA 峡谷地表贴图 + 1024x1024 凹凸细节图 + 粗糙度图 + 动态战争迷雾纹理

import * as THREE from 'three';
import { BUSH_ZONES, JUNGLE_CAMP_SPECS, ROCK_OBSTACLES, TURRET_SPECS } from '../sim/MobaMapData';
import { VISION_GRID_SIZE } from '../sim/MobaVisionSystem';

export interface MobaTexturePack {
  terrainAlbedo: THREE.CanvasTexture;
  terrainBump: THREE.CanvasTexture;
  terrainRoughness: THREE.CanvasTexture;
  fogTexture: THREE.DataTexture;
  fogData: Uint8Array;
  dispose: () => void;
}

export function createMobaTexturePack(): MobaTexturePack {
  const size = 2048;
  const albedoCanvas = document.createElement('canvas');
  albedoCanvas.width = size;
  albedoCanvas.height = size;
  const ctx = albedoCanvas.getContext('2d')!;

  const bumpSize = 1024;
  const bumpCanvas = document.createElement('canvas');
  bumpCanvas.width = bumpSize;
  bumpCanvas.height = bumpSize;
  const bctx = bumpCanvas.getContext('2d')!;
  bctx.fillStyle = '#787878';
  bctx.fillRect(0, 0, bumpSize, bumpSize);

  const toPx = (worldMeters: number) => (worldMeters / 160) * size;
  const toBPx = (worldMeters: number) => (worldMeters / 160) * bumpSize;

  let seed = 42071;
  const rand = () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };

  // 1. 阳光草甸基底（蓝方暖翠绿 -> 中河道清润绿 -> 红方微暖秋苔绿）
  const bgGrad = ctx.createLinearGradient(0, size, size, 0);
  bgGrad.addColorStop(0, '#467a44');
  bgGrad.addColorStop(0.45, '#4f8648');
  bgGrad.addColorStop(0.55, '#4a7f46');
  bgGrad.addColorStop(1, '#587842');
  ctx.fillStyle = bgGrad;
  ctx.fillRect(0, 0, size, size);

  // 2. 大面积手绘风格草地明暗色块与笔触质感
  for (let i = 0; i < 1800; i++) {
    const x = rand() * size;
    const y = rand() * size;
    const rx = 18 + rand() * 52;
    const ry = 10 + rand() * 34;
    const ang = rand() * Math.PI;
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(ang);
    ctx.fillStyle =
      rand() > 0.48
        ? `rgba(116, 176, 84, ${0.06 + rand() * 0.08})`
        : `rgba(34, 72, 38, ${0.07 + rand() * 0.09})`;
    ctx.beginPath();
    ctx.ellipse(0, 0, rx, ry, 0, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();
  }

  // 细腻草叶笔触与零星野花
  for (let i = 0; i < 14000; i++) {
    const x = rand() * size;
    const y = rand() * size;
    const len = 3 + rand() * 7;
    const ang = -Math.PI / 2 + (rand() - 0.5) * 0.9;
    ctx.strokeStyle = rand() > 0.45 ? 'rgba(138, 198, 96, 0.24)' : 'rgba(28, 62, 32, 0.22)';
    ctx.lineWidth = 1.2;
    ctx.beginPath();
    ctx.moveTo(x, y);
    ctx.lineTo(x + Math.cos(ang) * len, y + Math.sin(ang) * len);
    ctx.stroke();
  }
  for (let i = 0; i < 650; i++) {
    const x = rand() * size;
    const y = rand() * size;
    ctx.fillStyle = rand() > 0.5 ? 'rgba(254, 240, 138, 0.55)' : 'rgba(224, 242, 254, 0.45)';
    ctx.beginPath();
    ctx.arc(x, y, 1.4 + rand() * 1.4, 0, Math.PI * 2);
    ctx.fill();
  }

  // 3. 野区空地泥土微斑与草丛下方深苔荫
  for (const camp of JUNGLE_CAMP_SPECS) {
    const cx = toPx(camp.x / 1000);
    const cz = toPx(camp.z / 1000);
    const cr = toPx(camp.kind === 'dragon' || camp.kind === 'baron' ? 11.5 : 6.2);
    const g = ctx.createRadialGradient(cx, cz, cr * 0.15, cx, cz, cr);
    if (camp.kind === 'dragon') {
      g.addColorStop(0, '#5a4336');
      g.addColorStop(0.65, '#6a5642');
      g.addColorStop(1, 'rgba(90, 74, 56, 0)');
    } else if (camp.kind === 'baron') {
      g.addColorStop(0, '#443652');
      g.addColorStop(0.65, '#4d4754');
      g.addColorStop(1, 'rgba(72, 65, 80, 0)');
    } else {
      g.addColorStop(0, '#7c6e53');
      g.addColorStop(0.7, 'rgba(112, 99, 73, 0.58)');
      g.addColorStop(1, 'rgba(112, 99, 73, 0)');
    }
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(cx, cz, cr, 0, Math.PI * 2);
    ctx.fill();

    // 大小龙坑地面刻画魔法仪式法阵
    if (camp.kind === 'dragon' || camp.kind === 'baron') {
      ctx.save();
      ctx.strokeStyle = camp.kind === 'dragon' ? 'rgba(251, 146, 60, 0.52)' : 'rgba(192, 132, 252, 0.52)';
      ctx.lineWidth = 4;
      ctx.beginPath();
      ctx.arc(cx, cz, toPx(6.6), 0, Math.PI * 2);
      ctx.stroke();
      ctx.setLineDash([14, 10]);
      ctx.lineWidth = 2.5;
      ctx.beginPath();
      ctx.arc(cx, cz, toPx(4.8), 0, Math.PI * 2);
      ctx.stroke();
      ctx.restore();
    }
  }

  for (const bz of BUSH_ZONES) {
    const bx = toPx(bz.x / 1000);
    const bzPx = toPx(bz.z / 1000);
    const br = toPx(bz.radiusFp / 1000 + 0.8);
    const g = ctx.createRadialGradient(bx, bzPx, br * 0.2, bx, bzPx, br);
    g.addColorStop(0, 'rgba(22, 56, 28, 0.65)');
    g.addColorStop(1, 'rgba(22, 56, 28, 0)');
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(bx, bzPx, br, 0, Math.PI * 2);
    ctx.fill();
  }

  // 4. 斜向下沉河道（浅滩卵石泥岸 + 深青碧水底）
  ctx.save();
  ctx.lineCap = 'round';
  ctx.strokeStyle = '#7e7054';
  ctx.lineWidth = toPx(18.5);
  ctx.beginPath();
  ctx.moveTo(toPx(15), toPx(15));
  ctx.lineTo(toPx(145), toPx(145));
  ctx.stroke();

  ctx.strokeStyle = '#536d68';
  ctx.lineWidth = toPx(14.0);
  ctx.beginPath();
  ctx.moveTo(toPx(16), toPx(16));
  ctx.lineTo(toPx(144), toPx(144));
  ctx.stroke();

  ctx.strokeStyle = '#245869';
  ctx.lineWidth = toPx(9.5);
  ctx.beginPath();
  ctx.moveTo(toPx(18), toPx(18));
  ctx.lineTo(toPx(142), toPx(142));
  ctx.stroke();
  ctx.restore();

  // 5. 三路精致青石板兵线大道（软苔泥边 + 暖灰石板 + 逐块石砖接缝与凹凸图）
  const drawPavedLane = (pts: Array<[number, number]>) => {
    ctx.save();
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';

    // 柔和青苔泥土路肩
    ctx.strokeStyle = 'rgba(122, 108, 78, 0.85)';
    ctx.lineWidth = toPx(12.2);
    ctx.beginPath();
    pts.forEach(([x, z], idx) => (idx === 0 ? ctx.moveTo(toPx(x), toPx(z)) : ctx.lineTo(toPx(x), toPx(z))));
    ctx.stroke();

    // 路缘石护边
    ctx.strokeStyle = '#8b8472';
    ctx.lineWidth = toPx(9.2);
    ctx.beginPath();
    pts.forEach(([x, z], idx) => (idx === 0 ? ctx.moveTo(toPx(x), toPx(z)) : ctx.lineTo(toPx(x), toPx(z))));
    ctx.stroke();

    // 温暖砂岩石板主路
    ctx.strokeStyle = '#c5bca5';
    ctx.lineWidth = toPx(7.8);
    ctx.beginPath();
    pts.forEach(([x, z], idx) => (idx === 0 ? ctx.moveTo(toPx(x), toPx(z)) : ctx.lineTo(toPx(x), toPx(z))));
    ctx.stroke();

    // 沿路径逐块绘制交错铺装石板与砖缝（同时写入凹凸贴图！）
    for (let s = 0; s < pts.length - 1; s++) {
      const [x0, z0] = pts[s];
      const [x1, z1] = pts[s + 1];
      const segLen = Math.hypot(x1 - x0, z1 - z0);
      const ang = Math.atan2(z1 - z0, x1 - x0);
      const stepM = 2.4;
      const steps = Math.floor(segLen / stepM);
      for (let k = 0; k < steps; k++) {
        const t = (k + 0.5) / Math.max(1, steps);
        const mx = x0 + (x1 - x0) * t;
        const mz = z0 + (z1 - z0) * t;
        const px = toPx(mx);
        const pz = toPx(mz);
        const bpx = toBPx(mx);
        const bpz = toBPx(mz);

        // 每排 3 块石板，明暗微调
        for (let row = -1; row <= 1; row++) {
          const lateral = row * 2.15 + ((k % 2) * 0.45 - 0.22);
          const ox = -Math.sin(ang) * lateral;
          const oz = Math.cos(ang) * lateral;
          const sx = px + toPx(ox);
          const sz = pz + toPx(oz);
          const shade = Math.floor(184 + (rand() - 0.5) * 28);
          ctx.save();
          ctx.translate(sx, sz);
          ctx.rotate(ang);
          ctx.fillStyle = `rgb(${shade}, ${shade - 8}, ${shade - 24})`;
          ctx.strokeStyle = 'rgba(72, 66, 54, 0.48)';
          ctx.lineWidth = 1.6;
          const bw = toPx(2.05);
          const bh = toPx(1.85);
          ctx.fillRect(-bw / 2, -bh / 2, bw, bh);
          ctx.strokeRect(-bw / 2, -bh / 2, bw, bh);
          ctx.restore();

          // 凹凸图刻出砖块凸起
          bctx.save();
          bctx.translate(bpx + toBPx(ox), bpz + toBPx(oz));
          bctx.rotate(ang);
          bctx.fillStyle = '#a8a8a8';
          bctx.strokeStyle = '#3c3c3c';
          bctx.lineWidth = 1.2;
          const bbw = toBPx(2.0);
          const bbh = toBPx(1.8);
          bctx.fillRect(-bbw / 2, -bbh / 2, bbw, bbh);
          bctx.strokeRect(-bbw / 2, -bbh / 2, bbw, bbh);
          bctx.restore();
        }
      }
    }
    ctx.restore();
  };

  drawPavedLane([
    [16, 126],
    [14, 24],
    [24, 14],
    [126, 16],
  ]);
  drawPavedLane([
    [26, 134],
    [80, 80],
    [134, 26],
  ]);
  drawPavedLane([
    [34, 144],
    [136, 146],
    [146, 136],
    [144, 34],
  ]);

  // 中路河道中心英雄徽记石盘
  {
    const cx = toPx(80);
    const cz = toPx(80);
    ctx.save();
    ctx.fillStyle = 'rgba(168, 162, 144, 0.72)';
    ctx.beginPath();
    ctx.arc(cx, cz, toPx(5.2), 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = 'rgba(234, 179, 8, 0.62)';
    ctx.lineWidth = 4;
    ctx.beginPath();
    ctx.arc(cx, cz, toPx(4.5), 0, Math.PI * 2);
    ctx.stroke();
    ctx.restore();
  }

  // 防御塔脚下圆形雕刻石台纹
  for (const t of TURRET_SPECS) {
    if (t.tier === 4) continue;
    const tx = toPx(t.x / 1000);
    const tz = toPx(t.z / 1000);
    ctx.save();
    ctx.fillStyle = '#9b9586';
    ctx.beginPath();
    ctx.arc(tx, tz, toPx(3.6), 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = t.team === 1 ? 'rgba(56, 189, 248, 0.65)' : 'rgba(248, 113, 113, 0.65)';
    ctx.lineWidth = 3.5;
    ctx.beginPath();
    ctx.arc(tx, tz, toPx(3.1), 0, Math.PI * 2);
    ctx.stroke();
    ctx.restore();
  }

  // 6. 蓝方左下 & 红方右上精致大理石高地圣殿广场
  const drawGrandCitadel = (cx: number, cz: number, mainTint: string, lightMarble: string, runeColor: string) => {
    const px = toPx(cx);
    const pz = toPx(cz);
    const pr = toPx(34);
    ctx.save();

    // 渐变大理石广场基底
    const g = ctx.createRadialGradient(px, pz, toPx(4), px, pz, pr);
    g.addColorStop(0, mainTint);
    g.addColorStop(0.58, lightMarble);
    g.addColorStop(0.84, '#8d9299');
    g.addColorStop(1, 'rgba(130, 134, 138, 0)');
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(px, pz, pr, 0, Math.PI * 2);
    ctx.fill();

    // 放射状大理石地砖拼接线
    ctx.strokeStyle = 'rgba(42, 48, 58, 0.34)';
    ctx.lineWidth = 2;
    for (let i = 0; i < 24; i++) {
      const a = (i / 24) * Math.PI * 2;
      ctx.beginPath();
      ctx.moveTo(px + Math.cos(a) * toPx(6), pz + Math.sin(a) * toPx(6));
      ctx.lineTo(px + Math.cos(a) * toPx(29), pz + Math.sin(a) * toPx(29));
      ctx.stroke();
    }

    // 精致金色与阵营符文双同心圈
    for (const ring of [
      { r: 10.5, w: 3.5, col: runeColor },
      { r: 17.5, w: 3, col: 'rgba(234, 179, 8, 0.58)' },
      { r: 24.5, w: 4, col: runeColor },
      { r: 29.0, w: 3, col: 'rgba(226, 232, 240, 0.38)' },
    ]) {
      ctx.strokeStyle = ring.col;
      ctx.lineWidth = ring.w;
      ctx.beginPath();
      ctx.arc(px, pz, toPx(ring.r), 0, Math.PI * 2);
      ctx.stroke();
    }
    ctx.restore();
  };

  drawGrandCitadel(14, 146, '#4d7aa8', '#7d92a8', 'rgba(56, 189, 248, 0.78)');
  drawGrandCitadel(146, 14, '#9a4d54', '#9e7d7e', 'rgba(248, 113, 113, 0.78)');

  // 7. 野区岩壁石纹肌理
  for (const obs of ROCK_OBSTACLES) {
    const ox = toPx(obs.x / 1000);
    const oz = toPx(obs.z / 1000);
    const or = toPx(obs.radiusFp / 1000 + 1.5);
    const rg = ctx.createRadialGradient(ox, oz, or * 0.2, ox, oz, or);
    rg.addColorStop(0, '#6a7278');
    rg.addColorStop(0.65, '#545d56');
    rg.addColorStop(1, 'rgba(68, 78, 66, 0)');
    ctx.fillStyle = rg;
    ctx.beginPath();
    ctx.arc(ox, oz, or, 0, Math.PI * 2);
    ctx.fill();
  }

  const terrainAlbedo = new THREE.CanvasTexture(albedoCanvas);
  terrainAlbedo.colorSpace = THREE.SRGBColorSpace;
  terrainAlbedo.anisotropy = 16;
  terrainAlbedo.needsUpdate = true;

  const terrainBump = new THREE.CanvasTexture(bumpCanvas);
  terrainBump.anisotropy = 8;
  terrainBump.needsUpdate = true;

  // 粗糙度贴图（河道光滑镜面反光，高地微光大理石，草地自然哑光）
  const roughCanvas = document.createElement('canvas');
  roughCanvas.width = 512;
  roughCanvas.height = 512;
  const rctx = roughCanvas.getContext('2d')!;
  rctx.fillStyle = '#cfcfcf';
  rctx.fillRect(0, 0, 512, 512);
  rctx.strokeStyle = '#303030';
  rctx.lineWidth = 44;
  rctx.beginPath();
  rctx.moveTo(52, 52);
  rctx.lineTo(460, 460);
  rctx.stroke();
  // 基地大理石微反光
  rctx.fillStyle = '#888888';
  rctx.beginPath();
  rctx.arc((14 / 160) * 512, (146 / 160) * 512, (28 / 160) * 512, 0, Math.PI * 2);
  rctx.arc((146 / 160) * 512, (14 / 160) * 512, (28 / 160) * 512, 0, Math.PI * 2);
  rctx.fill();
  const terrainRoughness = new THREE.CanvasTexture(roughCanvas);
  terrainRoughness.needsUpdate = true;

  // 动态战争迷雾 DataTexture (80x80 RGBA)
  const fogData = new Uint8Array(VISION_GRID_SIZE * VISION_GRID_SIZE * 4);
  for (let i = 0; i < VISION_GRID_SIZE * VISION_GRID_SIZE; i++) {
    fogData[i * 4] = 255;
    fogData[i * 4 + 1] = 255;
    fogData[i * 4 + 2] = 255;
    fogData[i * 4 + 3] = 255;
  }
  const fogTexture = new THREE.DataTexture(fogData, VISION_GRID_SIZE, VISION_GRID_SIZE, THREE.RGBAFormat);
  fogTexture.magFilter = THREE.LinearFilter;
  fogTexture.minFilter = THREE.LinearFilter;
  fogTexture.wrapS = THREE.ClampToEdgeWrapping;
  fogTexture.wrapT = THREE.ClampToEdgeWrapping;
  fogTexture.needsUpdate = true;

  return {
    terrainAlbedo,
    terrainBump,
    terrainRoughness,
    fogTexture,
    fogData,
    dispose: () => {
      terrainAlbedo.dispose();
      terrainBump.dispose();
      terrainRoughness.dispose();
      fogTexture.dispose();
    },
  };
}
