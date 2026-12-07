// 英雄峡谷高打击感 3D 技能与战斗特效系统（近战斩击弧光、360° 旋风斧刃、扇形钩爪/烈焰波、天降巨剑/断头台、双核激光、冲刺残影、动态追踪法阵）

import * as THREE from 'three';
import { sampleTerrainHeightMeters } from '../sim/MobaMapData';
import { HeroUnit, ProjectileUnit, SimVisualEvent, ZoneUnit } from '../sim/MobaSimTypes';

interface TransientEffect {
  mesh: THREE.Object3D;
  life: number;
  maxLife: number;
  kind: 'ring' | 'beam' | 'pillar' | 'click' | 'slash' | 'spin' | 'cone' | 'sky_drop' | 'dome';
  startY?: number;
  endY?: number;
}

export interface FloatingTextItem {
  id: number;
  worldX: number;
  worldY: number;
  worldZ: number;
  vx: number;
  text: string;
  color: string;
  emphasis: 'normal' | 'crit' | 'self_hurt';
  life: number;
  maxLife: number;
}

export class MobaVfxSystem {
  readonly group = new THREE.Group();
  private transientEffects: TransientEffect[] = [];
  private projectileMeshes = new Map<number, THREE.Group>();
  private zoneMeshes = new Map<number, THREE.Group>();
  readonly floatingTexts: FloatingTextItem[] = [];
  private nextTextId = 1;

  consumeSimEvents(
    events: SimVisualEvent[],
    onBanner?: (text: string, team?: number) => void,
    opts?: { followSeat?: number; isVisibleAt?: (xFp: number, zFp: number) => boolean },
  ): void {
    const followSeat = opts?.followSeat ?? -1;
    const isVisibleAt = opts?.isVisibleAt;
    for (let i = 0; i < events.length; i++) {
      const ev = events[i];
      const wx = ev.x / 1000;
      const wz = ev.z / 1000;
      const wy = sampleTerrainHeightMeters(wx, wz);

      switch (ev.kind) {
        case 'move_click':
          this.spawnClickMarker(wx, wy + 0.14, wz, ev.color ?? '#4ade80');
          break;

        case 'melee_slash':
          this.spawnMeleeSlash(
            wx,
            wy + 1.35,
            wz,
            ev.facingDeg10 ?? 0,
            Math.max(1.8, (ev.radiusFp ?? 3200) / 1000),
            ev.color ?? '#fde047',
          );
          break;

        case 'skill_cast':
          // 施法瞬间浮现清晰技能名 + 脚下发光触发环
          this.spawnPulseRing(wx, wy + 0.18, wz, Math.max(1.6, Math.min(4.2, (ev.radiusFp ?? 2600) / 1000)), ev.color ?? '#38bdf8', 0.45);
          if (ev.text) {
            this.floatingTexts.push({
              id: this.nextTextId++,
              worldX: wx,
              worldY: wy + 4.1,
              worldZ: wz,
              vx: 0,
              text: ev.text,
              color: ev.color ?? '#fde047',
              emphasis: 'normal',
              life: 0,
              maxLife: 0.9,
            });
          }
          break;

        case 'skill_hit':
          this.spawnPulseRing(wx, wy + 0.22, wz, Math.max(1.8, (ev.radiusFp ?? 2600) / 1000), ev.color ?? '#f87171', 0.48);
          this.spawnDomeBurst(wx, wy + 0.15, wz, Math.max(1.2, (ev.radiusFp ?? 2200) / 1400), ev.color ?? '#f87171', 0.36);
          break;

        case 'spin_slash':
          // 诺克 Q 外圈猩红大斧 360° 环斩 / 德玛 E 金色审判旋风 / 影刃 E 暗影环斩
          this.spawnSpinSlash(wx, wy + 1.15, wz, Math.max(3.8, (ev.radiusFp ?? 4800) / 1000), ev.color ?? '#ef4444');
          this.spawnPulseRing(wx, wy + 0.2, wz, Math.max(4.0, (ev.radiusFp ?? 5200) / 1000), ev.color ?? '#ef4444', 0.55);
          break;

        case 'cone_wave':
          // 诺克 E 无情铁手猩红钩爪扇形波 / 烈焰 W 炽烈火扇
          this.spawnConeWave(
            wx,
            wy + 0.35,
            wz,
            ev.facingDeg10 ?? 0,
            Math.max(4.5, (ev.radiusFp ?? 6500) / 1000),
            ev.color ?? '#ef4444',
          );
          break;

        case 'laser_beam':
          if (ev.x2 !== undefined && ev.z2 !== undefined) {
            const tx = ev.x2 / 1000;
            const tz = ev.z2 / 1000;
            const ty = sampleTerrainHeightMeters(tx, tz);
            this.spawnDualLaser(wx, wy + 1.5, wz, tx, ty + 1.5, tz, Math.max(0.55, (ev.radiusFp ?? 1800) / 2800), ev.color ?? '#fde047', 0.65);
          }
          break;

        case 'sky_execute':
          // 诺克 R 诺克萨斯断头台（巨型猩红战斧天降劈斩） / 德玛 R 德玛西亚正义（巨型金色圣剑天降）
          this.spawnSkyExecute(wx, wy, wz, ev.skillId ?? 1024, ev.color ?? '#ef4444');
          break;

        case 'dash_trail':
          if (ev.x2 !== undefined && ev.z2 !== undefined) {
            const tx = ev.x2 / 1000;
            const tz = ev.z2 / 1000;
            const ty = sampleTerrainHeightMeters(tx, tz);
            this.spawnDualLaser(wx, wy + 1.2, wz, tx, ty + 1.2, tz, 0.42, ev.color ?? '#fde047', 0.42);
            this.spawnPulseRing(wx, wy + 0.2, wz, 2.0, ev.color ?? '#fde047', 0.4);
            this.spawnPulseRing(tx, ty + 0.2, tz, 2.6, ev.color ?? '#fde047', 0.5);
          }
          break;

        case 'buff_aura':
          // 诺克 W 致残打击猩红充能 / 德玛 Q/W / 光辉 W 护盾脉冲球 + 升腾光柱
          this.spawnDomeBurst(wx, wy + 0.8, wz, 2.2, ev.color ?? '#ef4444', 0.6);
          this.spawnPillar(wx, wy, wz, ev.color ?? '#ef4444', 0.65, 1.5);
          break;

        case 'meteor_slam':
          // 熔岩巨像 R 势不可挡 / 烈焰 R 提伯斯陨石砸落 / 星灵 R 全图祈愿光柱
          this.spawnPillar(wx, wy, wz, ev.color ?? '#f97316', 0.95, 2.2);
          this.spawnDomeBurst(wx, wy + 0.2, wz, Math.max(3.2, (ev.radiusFp ?? 4500) / 1000), ev.color ?? '#f97316', 0.65);
          this.spawnPulseRing(wx, wy + 0.25, wz, Math.max(3.8, (ev.radiusFp ?? 4800) / 1000), ev.color ?? '#fde047', 0.72);
          break;

        case 'attack_beam':
          // 已全部迁移为真实 3D 追踪炮弹，不再绘制激光直线
          break;

        case 'damage_text':
        case 'heal_text':
        case 'gold_text': {
          // 战争迷雾外不泄露伤害/回血/金币飘字；主角受伤使用醒目大红字
          const involvesSelf =
            followSeat >= 0 && (ev.targetSeat === followSeat || ev.seat === followSeat);
          if (!involvesSelf && isVisibleAt && !isVisibleAt(ev.x, ev.z)) {
            break;
          }
          const isSelfHurt = ev.kind === 'damage_text' && followSeat >= 0 && ev.targetSeat === followSeat;
          const color = isSelfHurt ? '#ff4444' : ev.color ?? '#ffffff';
          const emphasis: 'normal' | 'crit' | 'self_hurt' = isSelfHurt
            ? 'self_hurt'
            : ev.emphasis ?? 'normal';
          const jitterX = (Math.random() - 0.5) * 1.1;
          this.floatingTexts.push({
            id: this.nextTextId++,
            worldX: wx + jitterX,
            worldY: wy + (isSelfHurt ? 3.5 : 2.9),
            worldZ: wz + (Math.random() - 0.5) * 0.5,
            vx: jitterX * 0.9,
            text: ev.text ?? '',
            color,
            emphasis,
            life: 0,
            maxLife: emphasis === 'normal' ? 0.95 : 1.15,
          });
          break;
        }

        case 'level_up':
          this.spawnPillar(wx, wy, wz, '#fde047', 1.2, 1.8);
          this.floatingTexts.push({
            id: this.nextTextId++,
            worldX: wx,
            worldY: wy + 3.9,
            worldZ: wz,
            vx: 0,
            text: ev.text ?? 'LEVEL UP!',
            color: '#fde047',
            emphasis: 'crit',
            life: 0,
            maxLife: 1.4,
          });
          break;

        case 'kill_banner':
        case 'tower_destroy':
        case 'epic_kill':
        case 'nexus_explode':
          if (ev.kind === 'nexus_explode') {
            const destroyedTeam = ev.team === 1 ? 2 : 1;
            this.triggerNexusExplosion(wx, wz, destroyedTeam);
          } else if (ev.kind === 'tower_destroy') {
            this.spawnDomeBurst(wx, wy + 1.0, wz, 5, '#fb923c', 1.1);
            this.spawnPulseRing(wx, wy + 0.4, wz, 7, '#fde047', 1.25);
          }
          if (onBanner && ev.text) {
            onBanner(ev.text, ev.team);
          }
          break;

        default:
          break;
      }
    }
  }

  // 水晶枢纽爆裂多波次终局大特效（能量穹顶 + 冲天光柱 + 双重金色/阵营冲击波环）
  triggerNexusExplosion(wx: number, wz: number, destroyedTeam: number): void {
    const wy = sampleTerrainHeightMeters(wx, wz);
    const teamColor = destroyedTeam === 1 ? '#38bdf8' : '#ef4444';
    this.spawnPillar(wx, wy, wz, '#fef08a', 2.0, 3.4);
    this.spawnPillar(wx, wy, wz, teamColor, 1.8, 2.2);
    this.spawnDomeBurst(wx, wy + 1.2, wz, 11.5, teamColor, 1.55);
    this.spawnDomeBurst(wx, wy + 0.8, wz, 7.5, '#fde047', 1.25);
    this.spawnPulseRing(wx, wy + 0.45, wz, 16.0, '#fde047', 1.7);
    this.spawnPulseRing(wx, wy + 0.6, wz, 12.0, teamColor, 1.45);
    this.floatingTexts.push({
      id: this.nextTextId++,
      worldX: wx,
      worldY: wy + 7.2,
      worldZ: wz,
      vx: 0,
      text: destroyedTeam === 1 ? '💥 蓝方水晶已摧毁！' : '💥 红方水晶已摧毁！',
      color: '#fde047',
      emphasis: 'crit',
      life: 0,
      maxLife: 2.2,
    });
  }

  spawnClickMarker(x: number, y: number, z: number, color: string): void {
    const g = new THREE.Group();
    const ringGeo = new THREE.RingGeometry(0.45, 0.75, 24);
    ringGeo.rotateX(-Math.PI / 2);
    const mat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.95,
      side: THREE.DoubleSide,
      depthWrite: false,
      polygonOffset: true,
      polygonOffsetFactor: -2,
    });
    const ring = new THREE.Mesh(ringGeo, mat);
    const cone = new THREE.Mesh(new THREE.ConeGeometry(0.28, 0.75, 4), mat);
    cone.rotation.x = Math.PI;
    cone.position.y = 0.65;
    g.add(ring, cone);
    g.position.set(x, y, z);
    this.group.add(g);
    this.transientEffects.push({ mesh: g, life: 0, maxLife: 0.55, kind: 'click' });
  }

  // 近战普攻弯月斩击弧光
  private spawnMeleeSlash(x: number, y: number, z: number, facingDeg10: number, radius: number, color: string): void {
    const geo = new THREE.RingGeometry(radius * 0.45, radius * 0.95, 18, 1, -Math.PI * 0.42, Math.PI * 0.84);
    geo.rotateX(-Math.PI / 2);
    const mat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.88,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const mesh = new THREE.Mesh(geo, mat);
    const fRad = (facingDeg10 / 10) * (Math.PI / 180);
    mesh.position.set(x, y, z);
    mesh.rotation.y = -fRad;
    this.group.add(mesh);
    this.transientEffects.push({ mesh, life: 0, maxLife: 0.24, kind: 'slash' });
  }

  // 360° 旋风巨斧/剑刃环斩（诺克 Q / 德玛 E / 影刃 E）
  private spawnSpinSlash(x: number, y: number, z: number, radius: number, color: string): void {
    const g = new THREE.Group();
    const outerGeo = new THREE.RingGeometry(radius * 0.58, radius, 36);
    outerGeo.rotateX(-Math.PI / 2);
    const outerMat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.88,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const outer = new THREE.Mesh(outerGeo, outerMat);

    // 亮白刀锋内沿弧光
    const edgeGeo = new THREE.RingGeometry(radius * 0.88, radius * 1.03, 36, 1, 0, Math.PI * 1.55);
    edgeGeo.rotateX(-Math.PI / 2);
    const edgeMat = new THREE.MeshBasicMaterial({
      color: '#ffffff',
      transparent: true,
      opacity: 0.92,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const edge = new THREE.Mesh(edgeGeo, edgeMat);
    edge.position.y = 0.08;

    g.add(outer, edge);
    g.position.set(x, y, z);
    this.group.add(g);
    this.transientEffects.push({ mesh: g, life: 0, maxLife: 0.48, kind: 'spin' });
  }

  // 巨大 3D 扇形冲击波（诺克 E 无情铁手猩红巨钩 / 烈焰 W 烈焰扇）
  private spawnConeWave(x: number, y: number, z: number, facingDeg10: number, range: number, color: string): void {
    const g = new THREE.Group();
    const halfCone = (44 * Math.PI) / 180;
    const fanGeo = new THREE.CircleGeometry(range, 24, -halfCone, halfCone * 2);
    fanGeo.rotateX(-Math.PI / 2);
    const fanMat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.45,
      side: THREE.DoubleSide,
      depthWrite: false,
      polygonOffset: true,
      polygonOffsetFactor: -2,
    });
    const fan = new THREE.Mesh(fanGeo, fanMat);

    // 锋利高亮弧形钩爪/烈焰前沿
    const arcGeo = new THREE.RingGeometry(range * 0.72, range * 1.02, 24, 1, -halfCone, halfCone * 2);
    arcGeo.rotateX(-Math.PI / 2);
    const arcMat = new THREE.MeshBasicMaterial({
      color: '#fef08a',
      transparent: true,
      opacity: 0.92,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const arc = new THREE.Mesh(arcGeo, arcMat);
    arc.position.y = 0.45;

    // 三道前突能量钩线
    const rayGeo = new THREE.BoxGeometry(range, 0.24, 0.22);
    const rayMat = new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.9 });
    for (const angOff of [-0.45, 0, 0.45]) {
      const ray = new THREE.Mesh(rayGeo, rayMat);
      ray.position.set(Math.cos(angOff) * (range * 0.5), 0.75, -Math.sin(angOff) * (range * 0.5));
      ray.rotation.y = angOff;
      g.add(ray);
    }

    g.add(fan, arc);
    const fRad = (facingDeg10 / 10) * (Math.PI / 180);
    g.position.set(x, y, z);
    g.rotation.y = -fRad;
    this.group.add(g);
    this.transientEffects.push({ mesh: g, life: 0, maxLife: 0.52, kind: 'cone' });
  }

  // 天降大招斩杀（诺克 R 猩红断头台巨斧 / 德玛 R 金色巨剑 / 影刃 R 血色十字）
  private spawnSkyExecute(x: number, y: number, z: number, skillId: number, color: string): void {
    const g = new THREE.Group();
    const isDarius = skillId === 1024;
    const isGaren = skillId === 1014;
    const matMain = new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.96 });
    const matCore = new THREE.MeshBasicMaterial({ color: '#ffffff', transparent: true, opacity: 0.95 });

    if (isDarius) {
      // 巨型猩红断头台战斧从天劈下
      const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.18, 0.18, 6.2, 10), matCore);
      shaft.position.y = 3.2;
      const axeBlade = new THREE.Mesh(new THREE.BoxGeometry(2.8, 2.2, 0.3), matMain);
      axeBlade.position.set(0.8, 1.4, 0);
      axeBlade.rotation.z = -0.25;
      g.add(shaft, axeBlade);
    } else if (isGaren) {
      // 德玛西亚金色天降巨剑
      const blade = new THREE.Mesh(new THREE.BoxGeometry(0.95, 5.8, 0.25), matMain);
      blade.position.y = 3.2;
      const guard = new THREE.Mesh(new THREE.BoxGeometry(2.6, 0.42, 0.45), matCore);
      guard.position.y = 5.6;
      const tip = new THREE.Mesh(new THREE.ConeGeometry(0.68, 1.4, 4), matCore);
      tip.rotation.x = Math.PI;
      tip.position.y = 0.0;
      g.add(blade, guard, tip);
    } else {
      // 影刃/盲僧 交叉裂空光斩
      const bar1 = new THREE.Mesh(new THREE.BoxGeometry(4.2, 0.35, 0.35), matMain);
      bar1.rotation.z = Math.PI / 4;
      bar1.position.y = 2.4;
      const bar2 = new THREE.Mesh(new THREE.BoxGeometry(4.2, 0.35, 0.35), matCore);
      bar2.rotation.z = -Math.PI / 4;
      bar2.position.y = 2.4;
      g.add(bar1, bar2);
    }

    g.position.set(x, y + 11, z);
    this.group.add(g);
    this.transientEffects.push({ mesh: g, life: 0, maxLife: 0.72, kind: 'sky_drop', startY: y + 11, endY: y + 0.5 });

    // 同步爆发通天光柱 + 双层地面震撼波
    this.spawnPillar(x, y, z, color, 0.85, 2.1);
    this.spawnPulseRing(x, y + 0.22, z, 4.8, color, 0.72);
    this.spawnPulseRing(x, y + 0.28, z, 3.0, '#ffffff', 0.55);
  }

  private spawnDualLaser(
    x1: number,
    y1: number,
    z1: number,
    x2: number,
    y2: number,
    z2: number,
    radius: number,
    color: string,
    maxLife: number,
  ): void {
    const p1 = new THREE.Vector3(x1, y1, z1);
    const p2 = new THREE.Vector3(x2, y2, z2);
    const dist = Math.max(0.4, p1.distanceTo(p2));
    const g = new THREE.Group();

    const outer = new THREE.Mesh(
      new THREE.CylinderGeometry(radius, radius * 1.15, dist, 12),
      new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.65, depthWrite: false }),
    );
    const core = new THREE.Mesh(
      new THREE.CylinderGeometry(radius * 0.45, radius * 0.45, dist, 10),
      new THREE.MeshBasicMaterial({ color: '#ffffff', transparent: true, opacity: 0.96, depthWrite: false }),
    );
    g.add(outer, core);
    g.position.copy(p1).lerp(p2, 0.5);
    g.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), p2.clone().sub(p1).normalize());
    this.group.add(g);
    this.transientEffects.push({ mesh: g, life: 0, maxLife, kind: 'beam' });
  }

  private spawnPulseRing(x: number, y: number, z: number, maxRadius: number, color: string, maxLife: number): void {
    const geo = new THREE.RingGeometry(maxRadius * 0.62, maxRadius, 36);
    geo.rotateX(-Math.PI / 2);
    const mat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.9,
      side: THREE.DoubleSide,
      depthWrite: false,
      polygonOffset: true,
      polygonOffsetFactor: -2,
    });
    const mesh = new THREE.Mesh(geo, mat);
    mesh.position.set(x, y, z);
    mesh.scale.setScalar(0.25);
    this.group.add(mesh);
    this.transientEffects.push({ mesh, life: 0, maxLife, kind: 'ring' });
  }

  private spawnDomeBurst(x: number, y: number, z: number, radius: number, color: string, maxLife: number): void {
    const geo = new THREE.SphereGeometry(radius, 18, 12, 0, Math.PI * 2, 0, Math.PI * 0.65);
    const mat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.55,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const mesh = new THREE.Mesh(geo, mat);
    mesh.position.set(x, y, z);
    mesh.scale.setScalar(0.35);
    this.group.add(mesh);
    this.transientEffects.push({ mesh, life: 0, maxLife, kind: 'dome' });
  }

  private spawnPillar(x: number, y: number, z: number, color: string, maxLife: number, radius = 1.45): void {
    const geo = new THREE.CylinderGeometry(radius * 0.78, radius, 9.5, 20, 1, true);
    const mat = new THREE.MeshBasicMaterial({
      color,
      transparent: true,
      opacity: 0.62,
      side: THREE.DoubleSide,
      depthWrite: false,
    });
    const mesh = new THREE.Mesh(geo, mat);
    mesh.position.set(x, y + 4.75, z);
    this.group.add(mesh);
    this.transientEffects.push({ mesh, life: 0, maxLife, kind: 'pillar' });
  }

  syncProjectilesAndZones(projectiles: ProjectileUnit[], zones: ZoneUnit[], heroes: HeroUnit[], alpha: number): void {
    const activeProjIds = new Set<number>();
    for (let i = 0; i < projectiles.length; i++) {
      const p = projectiles[i];
      if (!p.alive) continue;
      activeProjIds.add(p.entityId);
      let g = this.projectileMeshes.get(p.entityId);
      if (!g) {
        g = new THREE.Group();
        const col = p.color || '#fde047';
        if (p.skillId === 1031) {
          // 影刃 Q：巨型旋转猩红四角手里剑
          const hub = new THREE.Mesh(new THREE.CylinderGeometry(0.28, 0.28, 0.14, 8), new THREE.MeshBasicMaterial({ color: '#18181b' }));
          g.add(hub);
          for (let k = 0; k < 4; k++) {
            const a = (k / 4) * Math.PI * 2;
            const blade = new THREE.Mesh(new THREE.ConeGeometry(0.24, 1.15, 4), new THREE.MeshBasicMaterial({ color: '#f43f5e' }));
            blade.rotation.z = -Math.PI / 2;
            blade.rotation.y = a;
            blade.position.set(Math.cos(a) * 0.65, 0, -Math.sin(a) * 0.65);
            g.add(blade);
          }
        } else if (p.skillId === 1074) {
          // 寒冰 R：超巨型 4.5 米冰晶魔法箭
          const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.22, 0.28, 3.8, 8), new THREE.MeshBasicMaterial({ color: '#7dd3fc' }));
          shaft.rotation.x = Math.PI / 2;
          const head = new THREE.Mesh(new THREE.ConeGeometry(0.72, 1.65, 6), new THREE.MeshBasicMaterial({ color: '#ffffff' }));
          head.rotation.x = Math.PI / 2;
          head.position.z = 2.4;
          const auraRing = new THREE.Mesh(new THREE.TorusGeometry(0.95, 0.1, 8, 20), new THREE.MeshBasicMaterial({ color: '#38bdf8', transparent: true, opacity: 0.78 }));
          auraRing.position.z = 1.2;
          g.add(shaft, head, auraRing);
        } else if (p.skillId === 1073) {
          // 寒冰 E 鹰击长空：凌空展翅飞行的发光冰晶猎鹰（带左右振翅双翼与冰蓝尾羽）
          const bodyMat = new THREE.MeshBasicMaterial({ color: '#e0f2fe' });
          const wingMat = new THREE.MeshBasicMaterial({
            color: '#7dd3fc',
            transparent: true,
            opacity: 0.88,
            side: THREE.DoubleSide,
          });
          const body = new THREE.Mesh(new THREE.ConeGeometry(0.36, 2.2, 6), bodyMat);
          body.rotation.x = Math.PI / 2;
          const tailFan = new THREE.Mesh(new THREE.ConeGeometry(0.55, 0.9, 4), wingMat);
          tailFan.rotation.x = -Math.PI / 2;
          tailFan.scale.set(1.2, 1, 0.25);
          tailFan.position.z = -1.25;

          const leftWingPivot = new THREE.Group();
          leftWingPivot.name = 'hawk_wing_l';
          const leftWing = new THREE.Mesh(new THREE.BoxGeometry(2.1, 0.08, 0.85), wingMat);
          leftWing.position.set(1.05, 0, -0.1);
          leftWing.rotation.y = -0.25;
          leftWingPivot.add(leftWing);

          const rightWingPivot = new THREE.Group();
          rightWingPivot.name = 'hawk_wing_r';
          const rightWing = new THREE.Mesh(new THREE.BoxGeometry(2.1, 0.08, 0.85), wingMat);
          rightWing.position.set(-1.05, 0, -0.1);
          rightWing.rotation.y = 0.25;
          rightWingPivot.add(rightWing);

          const halo = new THREE.Mesh(
            new THREE.RingGeometry(0.8, 1.15, 20),
            new THREE.MeshBasicMaterial({ color: '#bae6fd', transparent: true, opacity: 0.55, side: THREE.DoubleSide, depthWrite: false }),
          );
          halo.rotation.x = -Math.PI / 2;
          halo.position.y = -0.3;

          g.add(body, tailFan, leftWingPivot, rightWingPivot, halo);
        } else if (p.skillId === 1072) {
          // 寒冰 W：锋利发光冰晶箭矢
          const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.08, 0.08, 2.0, 6), new THREE.MeshBasicMaterial({ color: '#7dd3fc' }));
          shaft.rotation.x = Math.PI / 2;
          const head = new THREE.Mesh(new THREE.ConeGeometry(0.24, 0.65, 4), new THREE.MeshBasicMaterial({ color: '#ffffff' }));
          head.rotation.x = Math.PI / 2;
          head.position.z = 1.2;
          g.add(shaft, head);
        } else if (p.skillId === 1041) {
          // 盲僧 Q：天音波月牙冲击波
          const arcGeo = new THREE.RingGeometry(0.55, 1.25, 16, 1, -Math.PI * 0.45, Math.PI * 0.9);
          arcGeo.rotateX(-Math.PI / 2);
          const wave = new THREE.Mesh(arcGeo, new THREE.MeshBasicMaterial({ color: '#7dd3fc', side: THREE.DoubleSide, transparent: true, opacity: 0.9 }));
          wave.rotation.y = Math.PI / 2;
          g.add(wave);
        } else if (p.skillId === 1051) {
          // 光辉 Q：双环耀眼光之束缚光球
          const orb = new THREE.Mesh(new THREE.SphereGeometry(0.55, 12, 12), new THREE.MeshBasicMaterial({ color: '#ffffff' }));
          const ring = new THREE.Mesh(new THREE.TorusGeometry(0.88, 0.12, 8, 20), new THREE.MeshBasicMaterial({ color: '#fde047' }));
          ring.rotation.x = Math.PI / 2;
          g.add(orb, ring);
        } else if (p.skillId === 1084 || p.skillId === 1082) {
          // 圣枪 W/R：高速拉长圣光射线弹
          const bolt = new THREE.Mesh(new THREE.CylinderGeometry(0.18, 0.12, 2.5, 8), new THREE.MeshBasicMaterial({ color: '#ffffff' }));
          bolt.rotation.x = Math.PI / 2;
          const glow = new THREE.Mesh(new THREE.CylinderGeometry(0.34, 0.22, 2.8, 8), new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.62, depthWrite: false }));
          glow.rotation.x = Math.PI / 2;
          g.add(bolt, glow);
        } else if (p.kind === 'turret') {
          // 防御塔能量炮弹：亮白炽核 + 阵营光球 + 旋转金环 + 短彗尾，从塔顶水晶弧线飞落
          const core = new THREE.Mesh(
            new THREE.SphereGeometry(0.42, 12, 12),
            new THREE.MeshBasicMaterial({ color: '#ffffff' }),
          );
          const aura = new THREE.Mesh(
            new THREE.SphereGeometry(0.74, 14, 14),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.78, depthWrite: false }),
          );
          const ring = new THREE.Mesh(
            new THREE.TorusGeometry(0.66, 0.085, 8, 18),
            new THREE.MeshBasicMaterial({ color: '#fde047', transparent: true, opacity: 0.9 }),
          );
          ring.name = 'turret_orb_ring';
          const tail = new THREE.Mesh(
            new THREE.ConeGeometry(0.38, 1.65, 8),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.48, depthWrite: false }),
          );
          tail.rotation.x = -Math.PI / 2;
          tail.position.z = -0.95;
          g.add(core, aura, ring, tail);
        } else if (p.kind === 'cannon') {
          // 炮车铁质炮弹：深金属实心弹丸 + 炽焰外晕 + 短火星尾，带抛物线弹道
          const ball = new THREE.Mesh(
            new THREE.SphereGeometry(0.32, 10, 10),
            new THREE.MeshStandardMaterial({ color: '#1e293b', roughness: 0.4, metalness: 0.85, emissive: col, emissiveIntensity: 0.45 }),
          );
          const aura = new THREE.Mesh(
            new THREE.SphereGeometry(0.48, 10, 10),
            new THREE.MeshBasicMaterial({ color: '#fb923c', transparent: true, opacity: 0.52, depthWrite: false }),
          );
          const tail = new THREE.Mesh(
            new THREE.ConeGeometry(0.22, 0.95, 6),
            new THREE.MeshBasicMaterial({ color: '#fde047', transparent: true, opacity: 0.55, depthWrite: false }),
          );
          tail.rotation.x = -Math.PI / 2;
          tail.position.z = -0.58;
          g.add(ball, aura, tail);
        } else if (p.kind === 'minion') {
          // 远程法师小兵魔法弹：清晰圆润的发光法球子弹（非激光）
          const core = new THREE.Mesh(
            new THREE.SphereGeometry(0.19, 8, 8),
            new THREE.MeshBasicMaterial({ color: '#ffffff' }),
          );
          const aura = new THREE.Mesh(
            new THREE.SphereGeometry(0.33, 10, 10),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.78, depthWrite: false }),
          );
          const tail = new THREE.Mesh(
            new THREE.ConeGeometry(0.14, 0.58, 6),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.45, depthWrite: false }),
          );
          tail.rotation.x = -Math.PI / 2;
          tail.position.z = -0.36;
          g.add(core, aura, tail);
        } else {
          const r = p.kind === 'skill' ? Math.max(0.45, p.radiusFp / 2000) : 0.25;
          const core = new THREE.Mesh(new THREE.SphereGeometry(r * 0.65, 10, 10), new THREE.MeshBasicMaterial({ color: '#ffffff' }));
          const aura = new THREE.Mesh(
            new THREE.SphereGeometry(r * 1.15, 12, 12),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.68, depthWrite: false }),
          );
          const tail = new THREE.Mesh(
            new THREE.ConeGeometry(r * 0.62, r * 2.2, 8),
            new THREE.MeshBasicMaterial({ color: col, transparent: true, opacity: 0.48, depthWrite: false }),
          );
          tail.rotation.x = -Math.PI / 2;
          tail.position.z = -r * 1.15;
          g.add(core, aura, tail);
        }
        this.group.add(g);
        this.projectileMeshes.set(p.entityId, g);
      }
      const wx = (p.prevX + (p.x - p.prevX) * alpha) / 1000;
      const wz = (p.prevZ + (p.z - p.prevZ) * alpha) / 1000;
      let wy = sampleTerrainHeightMeters(wx, wz) + 1.48;
      if (p.kind === 'turret') {
        // 防御塔炮弹从塔顶 7.25m 沿精确弧线飞落至目标 1.55m 高度
        const sx = (p.startX ?? p.prevX) / 1000;
        const sz = (p.startZ ?? p.prevZ) / 1000;
        const totalM = Math.max(1.5, (p.initDistFp ?? 9500) / 1000);
        const flown = Math.hypot(wx - sx, wz - sz);
        const tArc = Math.min(1, flown / totalM);
        wy = sampleTerrainHeightMeters(wx, wz) + 7.25 * (1 - tArc) + 1.55 * tArc;
        const ring = g.getObjectByName('turret_orb_ring');
        if (ring) {
          ring.rotation.x += 0.22;
          ring.rotation.y += 0.18;
        }
      } else if (p.kind === 'cannon') {
        // 炮车炮弹按精确距离走抛物线弧度飞向目标
        const sx = (p.startX ?? p.prevX) / 1000;
        const sz = (p.startZ ?? p.prevZ) / 1000;
        const totalM = Math.max(1.5, (p.initDistFp ?? 6500) / 1000);
        const flown = Math.hypot(wx - sx, wz - sz);
        const tArc = Math.min(1, flown / totalM);
        wy = sampleTerrainHeightMeters(wx, wz) + 1.35 + Math.sin(tArc * Math.PI) * 1.45;
      } else if (p.kind === 'minion') {
        wy = sampleTerrainHeightMeters(wx, wz) + 1.32;
      } else if (p.skillId === 1073) {
        // 冰晶猎鹰高空 3.4m 振翅滑翔飞越峡谷
        wy = sampleTerrainHeightMeters(wx, wz) + 3.4;
        const flap = Math.sin(performance.now() * 0.018 + p.entityId) * 0.48;
        const wl = g.getObjectByName('hawk_wing_l');
        const wr = g.getObjectByName('hawk_wing_r');
        if (wl) wl.rotation.z = flap;
        if (wr) wr.rotation.z = -flap;
      }
      g.position.set(wx, wy, wz);
      if (p.skillId === 1031) {
        g.rotation.y += 0.35;
      } else {
        const dx = p.x - p.prevX;
        const dz = p.z - p.prevZ;
        if (Math.abs(dx) + Math.abs(dz) > 5) {
          g.rotation.y = Math.atan2(dx, dz);
        } else if (Math.abs(p.dirX) + Math.abs(p.dirZ) > 0) {
          g.rotation.y = Math.atan2(p.dirX, p.dirZ);
        }
      }
    }
    this.projectileMeshes.forEach((g, id) => {
      if (!activeProjIds.has(id)) {
        this.group.remove(g);
        this.disposeObject(g);
        this.projectileMeshes.delete(id);
      }
    });

    const activeZoneIds = new Set<number>();
    for (let i = 0; i < zones.length; i++) {
      const z = zones[i];
      if (!z.alive) continue;
      activeZoneIds.add(z.entityId);
      let g = this.zoneMeshes.get(z.entityId);
      if (!g) {
        g = new THREE.Group();
        const r = Math.max(1.6, z.radiusFp / 1000);
        if (z.skillId === 1073) {
          // 寒冰 E 鹰击长空侦查区：极淡冰蓝柔光 + 极细 18cm 扫描细线 + 中心悬浮冰鹰信标（告别粗白大圈）
          const fillGeo = new THREE.CircleGeometry(r, 48);
          fillGeo.rotateX(-Math.PI / 2);
          const fill = new THREE.Mesh(
            fillGeo,
            new THREE.MeshBasicMaterial({
              color: '#38bdf8',
              transparent: true,
              opacity: 0.06,
              side: THREE.DoubleSide,
              depthWrite: false,
              polygonOffset: true,
              polygonOffsetFactor: -2,
            }),
          );
          const thinBorderGeo = new THREE.RingGeometry(Math.max(0.5, r - 0.18), r, 56);
          thinBorderGeo.rotateX(-Math.PI / 2);
          const thinBorder = new THREE.Mesh(
            thinBorderGeo,
            new THREE.MeshBasicMaterial({
              color: '#7dd3fc',
              transparent: true,
              opacity: 0.52,
              side: THREE.DoubleSide,
              depthWrite: false,
              polygonOffset: true,
              polygonOffsetFactor: -3,
            }),
          );
          thinBorder.position.y = 0.04;
          const beaconOrb = new THREE.Mesh(
            new THREE.OctahedronGeometry(0.65, 0),
            new THREE.MeshBasicMaterial({ color: '#bae6fd', transparent: true, opacity: 0.85 }),
          );
          beaconOrb.position.y = 3.2;
          const beaconRing = new THREE.Mesh(
            new THREE.TorusGeometry(1.15, 0.07, 8, 24),
            new THREE.MeshBasicMaterial({ color: '#38bdf8', transparent: true, opacity: 0.72 }),
          );
          beaconRing.rotation.x = Math.PI / 2;
          beaconRing.position.y = 3.2;
          g.add(fill, thinBorder, beaconOrb, beaconRing);
        } else {
          // 诺克 Q (1021) 等伤害/控制法阵
          const fillGeo = new THREE.CircleGeometry(r, 36);
          fillGeo.rotateX(-Math.PI / 2);
          const fill = new THREE.Mesh(
            fillGeo,
            new THREE.MeshBasicMaterial({
              color: z.color || '#ef4444',
              transparent: true,
              opacity: z.skillId === 1021 ? 0.28 : 0.34,
              side: THREE.DoubleSide,
              depthWrite: false,
              polygonOffset: true,
              polygonOffsetFactor: -2,
            }),
          );
          const borderGeo = new THREE.RingGeometry(r * (z.skillId === 1021 ? 0.62 : 0.88), r, 36);
          borderGeo.rotateX(-Math.PI / 2);
          const border = new THREE.Mesh(
            borderGeo,
            new THREE.MeshBasicMaterial({
              color: z.skillId === 1021 ? '#ff4444' : '#ffffff',
              transparent: true,
              opacity: 0.85,
              side: THREE.DoubleSide,
              depthWrite: false,
              polygonOffset: true,
              polygonOffsetFactor: -3,
            }),
          );
          border.position.y = 0.04;
          g.add(fill, border);
        }
        this.group.add(g);
        this.zoneMeshes.set(z.entityId, g);
      }
      // 诺克 Q 蓄力期间 60fps 紧跟诺克插值位置移动！
      let wx = z.x / 1000;
      let wz = z.z / 1000;
      if (z.skillId === 1021) {
        const owner = heroes[z.ownerSeat];
        if (owner && owner.alive) {
          wx = (owner.prevX + (owner.x - owner.prevX) * alpha) / 1000;
          wz = (owner.prevZ + (owner.z - owner.prevZ) * alpha) / 1000;
        }
      }
      g.position.set(wx, sampleTerrainHeightMeters(wx, wz) + 0.18, wz);
      g.rotation.y += 0.08;
    }
    this.zoneMeshes.forEach((g, id) => {
      if (!activeZoneIds.has(id)) {
        this.group.remove(g);
        this.disposeObject(g);
        this.zoneMeshes.delete(id);
      }
    });
  }

  update(dtSec: number): void {
    for (let i = this.transientEffects.length - 1; i >= 0; i--) {
      const eff = this.transientEffects[i];
      eff.life += dtSec;
      const ratio = Math.min(1, eff.life / eff.maxLife);

      if (eff.kind === 'ring') {
        eff.mesh.scale.setScalar(0.25 + ratio * 0.95);
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.9);
      } else if (eff.kind === 'dome') {
        eff.mesh.scale.setScalar(0.35 + ratio * 0.95);
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.62);
      } else if (eff.kind === 'slash') {
        eff.mesh.rotation.y += dtSec * 8.5;
        eff.mesh.scale.setScalar(0.85 + ratio * 0.35);
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.92);
      } else if (eff.kind === 'spin') {
        eff.mesh.rotation.y += dtSec * 15;
        eff.mesh.scale.setScalar(0.75 + ratio * 0.35);
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.92);
      } else if (eff.kind === 'cone') {
        const ease = 1 - (1 - ratio) * (1 - ratio);
        eff.mesh.scale.setScalar(0.45 + ease * 0.65);
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.88);
      } else if (eff.kind === 'sky_drop') {
        // 前 32% 快速坠落砸地，后 68% 驻留闪耀淡出
        const dropT = Math.min(1, ratio / 0.32);
        const startY = eff.startY ?? 12;
        const endY = eff.endY ?? 0.5;
        eff.mesh.position.y = startY + (endY - startY) * (dropT * dropT);
        if (ratio > 0.45) {
          this.setGroupOpacity(eff.mesh, (1 - (ratio - 0.45) / 0.55) * 0.96);
        }
      } else if (eff.kind === 'click') {
        eff.mesh.scale.setScalar(1.15 - ratio * 0.65);
        eff.mesh.rotation.y += dtSec * 4;
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.92);
      } else {
        this.setGroupOpacity(eff.mesh, (1 - ratio) * 0.88);
      }

      if (eff.life >= eff.maxLife) {
        this.group.remove(eff.mesh);
        this.disposeObject(eff.mesh);
        this.transientEffects.splice(i, 1);
      }
    }

    for (let i = this.floatingTexts.length - 1; i >= 0; i--) {
      const ft = this.floatingTexts[i];
      ft.life += dtSec;
      const ratio = ft.life / Math.max(0.01, ft.maxLife);
      // 弹出初速度更快，后段缓缓悬停消失，打击感十足
      ft.worldY += dtSec * (2.8 * (1 - ratio * 0.6));
      ft.worldX += ft.vx * dtSec;
      if (ft.life >= ft.maxLife) {
        this.floatingTexts.splice(i, 1);
      }
    }
  }

  private setGroupOpacity(obj: THREE.Object3D, opacity: number): void {
    obj.traverse((child) => {
      const mat = (child as THREE.Mesh).material as THREE.MeshBasicMaterial | undefined;
      if (mat && 'opacity' in mat) {
        mat.opacity = Math.max(0, opacity);
      }
    });
  }

  private disposeObject(obj: THREE.Object3D): void {
    obj.traverse((child) => {
      const mesh = child as THREE.Mesh;
      mesh.geometry?.dispose();
      if (mesh.material && !Array.isArray(mesh.material)) {
        mesh.material.dispose();
      }
    });
  }

  dispose(): void {
    this.projectileMeshes.forEach((g) => this.disposeObject(g));
    this.zoneMeshes.forEach((g) => this.disposeObject(g));
    this.projectileMeshes.clear();
    this.zoneMeshes.clear();
  }
}
