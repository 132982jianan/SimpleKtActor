// 峡谷高颜值场景道具：多层级松柏森林、青苔岩块、弧形摇曳草丛、暖光路灯火盆、雕花石柱能量防御塔与宏伟双环水晶枢纽

import * as THREE from 'three';
import { BUSH_ZONES, ROCK_OBSTACLES, sampleTerrainHeightMeters } from '../sim/MobaMapData';
import { HeroUnit, TurretUnit } from '../sim/MobaSimTypes';

export interface TurretVisual {
  entityId: number;
  specId: string;
  tier: number;
  team: number;
  group: THREE.Group;
  crystal: THREE.Object3D;
  ring?: THREE.Object3D;
  outerRing?: THREE.Object3D;
  rangeRing?: THREE.Mesh;
  alive: boolean;
}

export interface MobaPropsHandle {
  group: THREE.Group;
  turretVisuals: Map<number, TurretVisual>;
  update: (elapsedSec: number, turrets: TurretUnit[], heroes: HeroUnit[], viewerTeam: number, followSeat?: number) => void;
  dispose: () => void;
}

export function buildMobaProps(initialTurrets: TurretUnit[]): MobaPropsHandle {
  const group = new THREE.Group();
  const disposables: Array<{ dispose: () => void }> = [];

  let seed = 9001;
  const rand = () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };

  // ==================== 1. 三层丰茂风格化松柏树林 + 青苔巨岩（InstancedMesh） ====================
  const treePositions: Array<{ x: number; z: number; scale: number; rot: number; tint: THREE.Color }> = [];
  const rockPositions: Array<{ x: number; z: number; sx: number; sy: number; sz: number; rot: number }> = [];

  const leafPalette = ['#2d6a36', '#387d3c', '#255a30', '#458a3e', '#2f7242'];

  for (const obs of ROCK_OBSTACLES) {
    const ox = obs.x / 1000;
    const oz = obs.z / 1000;
    const orad = obs.radiusFp / 1000;
    // 岩壁中央放置 3~4 块交错雕刻巨岩
    for (let r = 0; r < 4; r++) {
      const a = (r / 4) * Math.PI * 2 + rand() * 0.6;
      const dist = r === 0 ? 0.3 : orad * (0.28 + rand() * 0.42);
      rockPositions.push({
        x: ox + Math.cos(a) * dist,
        z: oz + Math.sin(a) * dist,
        sx: 1.5 + rand() * 1.4,
        sy: 1.1 + rand() * 1.1,
        sz: 1.4 + rand() * 1.3,
        rot: rand() * Math.PI * 2,
      });
    }
    // 岩壁边缘点缀丰茂松树
    const count = 6;
    for (let i = 0; i < count; i++) {
      const ang = (i / count) * Math.PI * 2 + rand() * 0.45;
      const dist = orad * (0.45 + rand() * 0.52);
      treePositions.push({
        x: ox + Math.cos(ang) * dist,
        z: oz + Math.sin(ang) * dist,
        scale: 0.8 + rand() * 0.48,
        rot: rand() * Math.PI * 2,
        tint: new THREE.Color(leafPalette[Math.floor(rand() * leafPalette.length)]),
      });
    }
  }
  // 地图外围群山松林
  for (let i = 0; i < 110; i++) {
    const edge = i % 4;
    let x = 2 + rand() * 156;
    let z = 2 + rand() * 156;
    if (edge === 0) z = 1.8 + rand() * 4.5;
    if (edge === 1) z = 153.5 + rand() * 4.5;
    if (edge === 2) x = 1.8 + rand() * 4.5;
    if (edge === 3) x = 153.5 + rand() * 4.5;
    treePositions.push({
      x,
      z,
      scale: 0.95 + rand() * 0.72,
      rot: rand() * Math.PI * 2,
      tint: new THREE.Color(leafPalette[Math.floor(rand() * leafPalette.length)]),
    });
  }

  const trunkGeo = new THREE.CylinderGeometry(0.24, 0.44, 2.2, 8);
  const trunkMat = new THREE.MeshStandardMaterial({ color: '#6b4a30', roughness: 0.92 });
  const tier1Geo = new THREE.ConeGeometry(1.95, 2.5, 9);
  const tier2Geo = new THREE.ConeGeometry(1.52, 2.3, 9);
  const tier3Geo = new THREE.ConeGeometry(1.02, 2.0, 9);
  const foliageMat = new THREE.MeshStandardMaterial({ color: '#ffffff', roughness: 0.82, metalness: 0.04 });
  const rockGeo = new THREE.DodecahedronGeometry(1.35, 1);
  const rockMat = new THREE.MeshStandardMaterial({ color: '#788488', roughness: 0.88, metalness: 0.08 });
  disposables.push(trunkGeo, trunkMat, tier1Geo, tier2Geo, tier3Geo, foliageMat, rockGeo, rockMat);

  const trunkInst = new THREE.InstancedMesh(trunkGeo, trunkMat, treePositions.length);
  const t1Inst = new THREE.InstancedMesh(tier1Geo, foliageMat, treePositions.length);
  const t2Inst = new THREE.InstancedMesh(tier2Geo, foliageMat, treePositions.length);
  const t3Inst = new THREE.InstancedMesh(tier3Geo, foliageMat, treePositions.length);
  trunkInst.castShadow = true;
  t1Inst.castShadow = true;
  t2Inst.castShadow = true;
  t3Inst.castShadow = true;
  t1Inst.receiveShadow = true;
  t2Inst.receiveShadow = true;

  const dummy = new THREE.Object3D();
  treePositions.forEach((tp, idx) => {
    const y = sampleTerrainHeightMeters(tp.x, tp.z);
    dummy.rotation.set(0, tp.rot, 0);
    dummy.scale.setScalar(tp.scale);
    dummy.position.set(tp.x, y + 1.0 * tp.scale, tp.z);
    dummy.updateMatrix();
    trunkInst.setMatrixAt(idx, dummy.matrix);

    dummy.position.set(tp.x, y + 2.4 * tp.scale, tp.z);
    dummy.updateMatrix();
    t1Inst.setMatrixAt(idx, dummy.matrix);
    t1Inst.setColorAt(idx, tp.tint.clone().multiplyScalar(0.86));

    dummy.position.set(tp.x, y + 3.65 * tp.scale, tp.z);
    dummy.rotation.set(0, tp.rot + 0.5, 0);
    dummy.updateMatrix();
    t2Inst.setMatrixAt(idx, dummy.matrix);
    t2Inst.setColorAt(idx, tp.tint);

    dummy.position.set(tp.x, y + 4.75 * tp.scale, tp.z);
    dummy.rotation.set(0, tp.rot + 1.1, 0);
    dummy.updateMatrix();
    t3Inst.setMatrixAt(idx, dummy.matrix);
    t3Inst.setColorAt(idx, tp.tint.clone().offsetHSL(0.02, 0.06, 0.08));
  });
  group.add(trunkInst, t1Inst, t2Inst, t3Inst);

  const rockInst = new THREE.InstancedMesh(rockGeo, rockMat, rockPositions.length);
  rockInst.castShadow = true;
  rockInst.receiveShadow = true;
  rockPositions.forEach((rp, idx) => {
    const y = sampleTerrainHeightMeters(rp.x, rp.z);
    dummy.position.set(rp.x, y + rp.sy * 0.42, rp.z);
    dummy.rotation.set(0.15, rp.rot, 0.1);
    dummy.scale.set(rp.sx, rp.sy, rp.sz);
    dummy.updateMatrix();
    rockInst.setMatrixAt(idx, dummy.matrix);
  });
  group.add(rockInst);

  // ==================== 2. 战略草丛簇（柔绿层次感长草叶，己方踏入变半透明提示隐身） ====================
  const bushGroups = new Map<number, { mesh: THREE.Group; mat: THREE.MeshStandardMaterial }>();
  const bladeGeo = new THREE.ConeGeometry(0.42, 2.35, 5);
  bladeGeo.translate(0, 1.15, 0);
  disposables.push(bladeGeo);

  for (const bz of BUSH_ZONES) {
    const bx = bz.x / 1000;
    const bzz = bz.z / 1000;
    const br = bz.radiusFp / 1000;
    const bMat = new THREE.MeshStandardMaterial({
      color: '#43a047',
      emissive: '#1b5e20',
      emissiveIntensity: 0.16,
      roughness: 0.78,
      transparent: true,
      opacity: 0.96,
    });
    disposables.push(bMat);
    const bGroup = new THREE.Group();
    const bladeCount = 24;
    for (let k = 0; k < bladeCount; k++) {
      const a = (k / bladeCount) * Math.PI * 2 + (k % 3) * 0.21;
      const r = br * (0.14 + ((k * 37) % 100) / 138);
      const px = bx + Math.cos(a) * r;
      const pz = bzz + Math.sin(a) * r;
      const py = sampleTerrainHeightMeters(px, pz);
      const blade = new THREE.Mesh(bladeGeo, bMat);
      blade.position.set(px, py - 0.1, pz);
      blade.rotation.set(Math.sin(a) * 0.28, a, -Math.cos(a) * 0.28);
      const sc = 0.78 + (k % 4) * 0.16;
      blade.scale.set(sc * 0.9, sc * 1.05, sc * 0.9);
      bGroup.add(blade);
    }
    group.add(bGroup);
    bushGroups.set(bz.bushId, { mesh: bGroup, mat: bMat });
  }

  // ==================== 3. 基地门廊与河道暖光火盆 ====================
  const brazierCoords: Array<[number, number]> = [
    [35, 125], [22, 114], [46, 138],
    [125, 35], [138, 46], [114, 22],
    [73, 73], [87, 87],
  ];
  const brazierStoneMat = new THREE.MeshStandardMaterial({ color: '#6b7280', roughness: 0.72, metalness: 0.2 });
  const flameMat = new THREE.MeshBasicMaterial({ color: '#fbbf24' });
  const brazierFlames: THREE.Mesh[] = [];
  const brazierPedGeo = new THREE.CylinderGeometry(0.45, 0.62, 1.4, 8);
  const flameGeo = new THREE.OctahedronGeometry(0.36, 0);
  disposables.push(brazierStoneMat, flameMat, brazierPedGeo, flameGeo);
  for (const [bx, bz] of brazierCoords) {
    const by = sampleTerrainHeightMeters(bx, bz);
    const ped = new THREE.Mesh(brazierPedGeo, brazierStoneMat);
    ped.position.set(bx, by + 0.7, bz);
    ped.castShadow = true;
    const fl = new THREE.Mesh(flameGeo, flameMat);
    fl.position.set(bx, by + 1.65, bz);
    fl.scale.set(0.9, 1.45, 0.9);
    group.add(ped, fl);
    brazierFlames.push(fl);
  }

  // ==================== 4. 雕纹大理石与鎏金守护防御塔 + 宏伟双环水晶枢纽 ====================
  const turretVisuals = new Map<number, TurretVisual>();
  const lightMarbleMat = new THREE.MeshStandardMaterial({ color: '#d6d3cb', roughness: 0.58, metalness: 0.12 });
  const darkMarbleMat = new THREE.MeshStandardMaterial({ color: '#5c6672', roughness: 0.65, metalness: 0.18 });
  const goldTrimMat = new THREE.MeshStandardMaterial({
    color: '#eab308',
    emissive: '#854d0e',
    emissiveIntensity: 0.25,
    roughness: 0.28,
    metalness: 0.78,
  });
  const blueGlowMat = new THREE.MeshStandardMaterial({
    color: '#7dd3fc',
    emissive: '#0284c7',
    emissiveIntensity: 1.75,
    roughness: 0.15,
    metalness: 0.25,
  });
  const redGlowMat = new THREE.MeshStandardMaterial({
    color: '#fca5a5',
    emissive: '#dc2626',
    emissiveIntensity: 1.75,
    roughness: 0.15,
    metalness: 0.25,
  });
  disposables.push(lightMarbleMat, darkMarbleMat, goldTrimMat, blueGlowMat, redGlowMat);

  for (const t of initialTurrets) {
    const tx = t.x / 1000;
    const tz = t.z / 1000;
    const ty = sampleTerrainHeightMeters(tx, tz);
    const glowMat = t.team === 1 ? blueGlowMat : redGlowMat;
    const tGroup = new THREE.Group();
    tGroup.position.set(tx, ty, tz);
    tGroup.userData = { entityId: t.entityId, entityKind: 'turret', team: t.team };

    if (t.tier === 4) {
      // 宏伟水晶枢纽：三层阶梯大理石圣坛 + 4 根内倾尖碑 + 双层反向旋转金环 + 巨型棱面水晶尖塔
      const step1 = new THREE.Mesh(new THREE.CylinderGeometry(3.8, 4.4, 0.75, 16), darkMarbleMat);
      step1.position.y = 0.38;
      step1.castShadow = true;
      step1.receiveShadow = true;
      const step2 = new THREE.Mesh(new THREE.CylinderGeometry(3.0, 3.55, 0.7, 16), lightMarbleMat);
      step2.position.y = 1.05;
      step2.castShadow = true;
      const goldBand = new THREE.Mesh(new THREE.TorusGeometry(3.12, 0.16, 10, 32), goldTrimMat);
      goldBand.rotation.x = Math.PI / 2;
      goldBand.position.y = 1.42;

      // 4 根内倾护卫方尖碑
      for (let p = 0; p < 4; p++) {
        const ang = (p / 4) * Math.PI * 2 + Math.PI / 4;
        const pylon = new THREE.Mesh(new THREE.BoxGeometry(0.68, 3.6, 0.68), lightMarbleMat);
        pylon.position.set(Math.cos(ang) * 2.55, 2.75, Math.sin(ang) * 2.55);
        pylon.lookAt(0, 4.4, 0);
        pylon.castShadow = true;
        tGroup.add(pylon);
      }

      const ring = new THREE.Mesh(new THREE.TorusGeometry(2.65, 0.18, 12, 36), goldTrimMat);
      ring.rotation.x = Math.PI / 2;
      ring.position.y = 3.9;

      const outerRing = new THREE.Mesh(new THREE.TorusGeometry(3.3, 0.12, 10, 36), glowMat);
      outerRing.rotation.x = Math.PI / 2.5;
      outerRing.position.y = 4.5;

      const crystal = new THREE.Mesh(new THREE.OctahedronGeometry(1.95, 0), glowMat);
      crystal.scale.set(0.85, 1.85, 0.85);
      crystal.position.y = 4.9;
      crystal.castShadow = true;

      tGroup.add(step1, step2, goldBand, ring, outerRing, crystal);
      group.add(tGroup);
      turretVisuals.set(t.entityId, {
        entityId: t.entityId,
        specId: t.specId,
        tier: t.tier,
        team: t.team,
        group: tGroup,
        crystal,
        ring,
        outerRing,
        alive: true,
      });
    } else {
      // 召唤师峡谷风格守护雕花防御塔：阶梯圆石台 + 鎏金腰带 + 4 肋雕花主柱 + 皇冠翼托 + 陀螺金环浮空晶核
      const plinth = new THREE.Mesh(new THREE.CylinderGeometry(1.75, 2.25, 1.05, 16), darkMarbleMat);
      plinth.position.y = 0.52;
      plinth.castShadow = true;
      plinth.receiveShadow = true;

      const baseCollar = new THREE.Mesh(new THREE.TorusGeometry(1.72, 0.14, 10, 24), goldTrimMat);
      baseCollar.rotation.x = Math.PI / 2;
      baseCollar.position.y = 1.08;

      const pillar = new THREE.Mesh(new THREE.CylinderGeometry(0.95, 1.42, 4.2, 16), lightMarbleMat);
      pillar.position.y = 3.15;
      pillar.castShadow = true;

      // 4 条石柱纵肋 + 阵营能量凹槽
      for (let b = 0; b < 4; b++) {
        const ang = (b / 4) * Math.PI * 2;
        const rib = new THREE.Mesh(new THREE.BoxGeometry(0.32, 3.8, 0.36), darkMarbleMat);
        rib.position.set(Math.cos(ang) * 1.16, 3.05, Math.sin(ang) * 1.16);
        rib.rotation.y = -ang;
        rib.castShadow = true;
        tGroup.add(rib);
      }

      const midCollar = new THREE.Mesh(new THREE.TorusGeometry(1.18, 0.11, 8, 24), goldTrimMat);
      midCollar.rotation.x = Math.PI / 2;
      midCollar.position.y = 4.95;

      const crownBase = new THREE.Mesh(new THREE.CylinderGeometry(1.58, 1.05, 0.85, 12), darkMarbleMat);
      crownBase.position.y = 5.55;
      crownBase.castShadow = true;

      // 4 片鎏金托翼
      for (let f = 0; f < 4; f++) {
        const ang = (f / 4) * Math.PI * 2 + Math.PI / 4;
        const fin = new THREE.Mesh(new THREE.BoxGeometry(0.28, 1.25, 0.55), goldTrimMat);
        fin.position.set(Math.cos(ang) * 1.38, 6.2, Math.sin(ang) * 1.38);
        fin.rotation.y = -ang;
        fin.rotation.z = -0.35;
        tGroup.add(fin);
      }

      const ring = new THREE.Mesh(new THREE.TorusGeometry(1.18, 0.09, 8, 24), goldTrimMat);
      ring.rotation.x = Math.PI / 2.2;
      ring.position.y = 7.25;

      const crystal = new THREE.Mesh(new THREE.OctahedronGeometry(0.86, 0), glowMat);
      crystal.scale.set(0.85, 1.4, 0.85);
      crystal.position.y = 7.25;
      crystal.castShadow = true;

      // 防御塔攻击警戒圈（敌方英雄靠近时动态显现，被塔锁定变高亮绯红警告）
      const rangeR = t.rangeFp / 1000;
      const rangeGeo = new THREE.RingGeometry(rangeR - 0.18, rangeR, 64);
      rangeGeo.rotateX(-Math.PI / 2);
      const rangeMat = new THREE.MeshBasicMaterial({
        color: '#fbbf24',
        transparent: true,
        opacity: 0.45,
        side: THREE.DoubleSide,
        depthWrite: false,
        polygonOffset: true,
        polygonOffsetFactor: -1,
      });
      const rangeRing = new THREE.Mesh(rangeGeo, rangeMat);
      rangeRing.position.y = 0.12;
      rangeRing.visible = false;
      disposables.push(rangeGeo, rangeMat);

      tGroup.add(plinth, baseCollar, pillar, midCollar, crownBase, ring, crystal, rangeRing);
      group.add(tGroup);
      turretVisuals.set(t.entityId, {
        entityId: t.entityId,
        specId: t.specId,
        tier: t.tier,
        team: t.team,
        group: tGroup,
        crystal,
        ring,
        rangeRing,
        alive: true,
      });
    }
  }

  const update = (elapsedSec: number, turrets: TurretUnit[], heroes: HeroUnit[], viewerTeam: number, followSeat = -1) => {
    const myHero = followSeat >= 0 ? heroes[followSeat] : undefined;
    for (let i = 0; i < turrets.length; i++) {
      const t = turrets[i];
      const vis = turretVisuals.get(t.entityId);
      if (!vis) continue;
      if (t.alive) {
        vis.crystal.visible = true;
        vis.crystal.rotation.y = elapsedSec * 1.6 + i;
        vis.crystal.position.y = (t.tier === 4 ? 4.9 : 7.25) + Math.sin(elapsedSec * 2.6 + i) * 0.24;
        if (vis.ring) {
          vis.ring.visible = true;
          vis.ring.rotation.z = elapsedSec * 1.1;
          vis.ring.rotation.y = elapsedSec * 0.65;
        }
        if (vis.outerRing) {
          vis.outerRing.visible = true;
          vis.outerRing.rotation.z = -elapsedSec * 0.85;
          vis.outerRing.rotation.x = Math.PI / 2.6 + Math.sin(elapsedSec) * 0.2;
        }
        if (vis.rangeRing) {
          if (myHero && myHero.alive && t.team !== myHero.team && t.tier < 4) {
            const distM = Math.hypot((myHero.x - t.x) / 1000, (myHero.z - t.z) / 1000);
            const showRange = distM <= t.rangeFp / 1000 + 6.5;
            vis.rangeRing.visible = showRange;
            if (showRange) {
              const rMat = vis.rangeRing.material as THREE.MeshBasicMaterial;
              const targetingMe = t.targetEntityId === myHero.entityId;
              rMat.color.set(targetingMe ? '#ef4444' : distM <= t.rangeFp / 1000 ? '#f97316' : '#fbbf24');
              rMat.opacity = targetingMe ? 0.65 + Math.sin(elapsedSec * 12) * 0.2 : 0.36;
            }
          } else {
            vis.rangeRing.visible = false;
          }
        }
        vis.group.scale.y = 1;
      } else {
        vis.crystal.visible = false;
        if (vis.ring) vis.ring.visible = false;
        if (vis.outerRing) vis.outerRing.visible = false;
        if (vis.rangeRing) vis.rangeRing.visible = false;
        vis.group.scale.y = 0.2;
      }
    }

    // 火盆火焰跳动
    for (let i = 0; i < brazierFlames.length; i++) {
      const fl = brazierFlames[i];
      fl.rotation.y = elapsedSec * 3.5 + i;
      const sc = 0.88 + Math.sin(elapsedSec * 8 + i * 1.7) * 0.16;
      fl.scale.set(0.9 * sc, 1.45 * sc, 0.9 * sc);
    }

    const occupiedBushSet = new Set<number>();
    for (let i = 0; i < heroes.length; i++) {
      const h = heroes[i];
      if (h.alive && h.bushId > 0 && (viewerTeam === 0 || h.team === viewerTeam)) {
        occupiedBushSet.add(h.bushId);
      }
    }
    bushGroups.forEach((bObj, bushId) => {
      bObj.mat.opacity = occupiedBushSet.has(bushId) ? 0.44 : 0.96;
    });
  };

  return {
    group,
    turretVisuals,
    update,
    dispose: () => {
      for (const d of disposables) {
        d.dispose();
      }
    },
  };
}
