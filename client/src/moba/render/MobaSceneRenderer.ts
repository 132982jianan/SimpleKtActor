// Three.js 写实 3D 英雄峡谷 60fps 渲染总控（插值同步、Raycaster 拾取、MOBA 相机控制、战争迷雾与小地图绘制）

import * as THREE from 'three';
import { getHeroDef } from '../sim/MobaConfigData';
import { MAP_SIZE_FP, sampleTerrainHeightMeters } from '../sim/MobaMapData';
import { MobaSimulation } from '../sim/MobaSimulation';
import { VISION_GRID_SIZE } from '../sim/MobaVisionSystem';
import { buildMobaEnvironment, MobaEnvironmentHandle } from './MobaEnvironmentBuilder';
import {
  animateHeroMeshRig,
  animateMinionMeshRig,
  createHeroMeshRig,
  createJungleMesh,
  createMinionMesh,
  createSummonMesh,
  HeroMeshRig,
  MinionMeshRig,
} from './MobaHeroMeshFactory';
import { buildMobaProps, MobaPropsHandle } from './MobaPropsBuilder';
import { buildMobaTerrain, MobaTerrainHandle } from './MobaTerrainBuilder';
import { createMobaTexturePack, MobaTexturePack } from './MobaTextureFactory';
import { MobaVfxSystem } from './MobaVfxSystem';

export interface ProjectedHpBar {
  id: number;
  screenX: number;
  screenY: number;
  hpPct: number;
  shieldPct: number;
  mpPct: number;
  level: number;
  label: string;
  team: number;
  isHero: boolean;
  isSelf: boolean;
  isTurret: boolean;
  isMinion?: boolean;
  isBigMinion?: boolean;
  bleedStacks?: number;
  hasDeathMark?: boolean;
  annieStacks?: number;
  noxianMight?: boolean;
  statusTag?: string; // 通用控制/专属状态徽章（眩晕/沉默/禁锢/双连射/熔岩反伤/专注/顺劈）
}

export interface ProjectedFloatText {
  id: number;
  screenX: number;
  screenY: number;
  text: string;
  color: string;
  opacity: number;
  emphasis: 'normal' | 'crit' | 'self_hurt';
}

export interface PickResult {
  worldXFp: number;
  worldZFp: number;
  hitEntityId: number;
  hitTeam: number;
}

export class MobaSceneRenderer {
  private container: HTMLElement;
  private renderer: THREE.WebGLRenderer;
  private scene: THREE.Scene;
  private camera: THREE.PerspectiveCamera;
  private raycaster = new THREE.Raycaster();

  private textures: MobaTexturePack;
  private terrain: MobaTerrainHandle;
  private env: MobaEnvironmentHandle;
  private props: MobaPropsHandle;
  readonly vfx: MobaVfxSystem;

  private heroRigs = new Map<number, HeroMeshRig>();
  private minionRigs = new Map<number, MinionMeshRig>();
  private jungleMeshes = new Map<number, THREE.Group>();
  private summonMeshes = new Map<number, THREE.Group>();
  private pickableGroup = new THREE.Group();

  // MOBA 相机焦点与缩放参数
  cameraFocusX = 24;
  cameraFocusZ = 136;
  cameraZoom = 34; // 距焦点斜距 (22..52)
  cameraLocked = true;
  followSeat = 0;
  viewerTeam = 1; // 1=蓝方战争迷雾, 2=红方战争迷雾, 0=上帝全视野

  private elapsedSec = 0;
  private projVec = new THREE.Vector3();

  constructor(container: HTMLElement, sim: MobaSimulation, mySeat: number, viewerTeam: number) {
    this.container = container;
    this.followSeat = mySeat;
    this.viewerTeam = viewerTeam;

    this.scene = new THREE.Scene();
    const w = Math.max(1, container.clientWidth);
    const h = Math.max(1, container.clientHeight);
    this.camera = new THREE.PerspectiveCamera(46, w / h, 0.5, 420);

    this.renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: 'high-performance' });
    this.renderer.setSize(w, h);
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.shadowMap.enabled = true;
    this.renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.08;
    container.appendChild(this.renderer.domElement);

    this.textures = createMobaTexturePack();
    this.terrain = buildMobaTerrain(this.textures);
    this.scene.add(this.terrain.group);

    this.env = buildMobaEnvironment(this.scene);
    this.props = buildMobaProps(sim.turrets);
    this.scene.add(this.props.group);

    this.vfx = new MobaVfxSystem();
    this.scene.add(this.vfx.group);
    this.scene.add(this.pickableGroup);

    // 预构建 10 位英雄 3D 关节模型
    for (const hero of sim.heroes) {
      const rig = createHeroMeshRig(hero, hero.seat === mySeat);
      this.heroRigs.set(hero.entityId, rig);
      this.pickableGroup.add(rig.root);
    }

    // 预构建 10 处野怪与大小龙模型
    for (const camp of sim.jungles) {
      const mesh = createJungleMesh(camp);
      mesh.visible = camp.alive;
      this.jungleMeshes.set(camp.entityId, mesh);
      this.pickableGroup.add(mesh);
    }

    const startHero = sim.heroes[mySeat];
    if (startHero) {
      this.cameraFocusX = startHero.x / 1000;
      this.cameraFocusZ = startHero.z / 1000;
    }
    this.applyCameraTransform();
  }

  resize(): void {
    const w = Math.max(1, this.container.clientWidth);
    const h = Math.max(1, this.container.clientHeight);
    this.camera.aspect = w / h;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(w, h);
  }

  adjustZoom(delta: number): void {
    this.cameraZoom = Math.max(18, Math.min(64, this.cameraZoom + delta));
  }

  panCameraBy(dx: number, dz: number): void {
    this.cameraFocusX = Math.max(6, Math.min(154, this.cameraFocusX + dx));
    this.cameraFocusZ = Math.max(6, Math.min(154, this.cameraFocusZ + dz));
  }

  focusWorldPoint(worldX: number, worldZ: number): void {
    this.cameraFocusX = Math.max(6, Math.min(154, worldX));
    this.cameraFocusZ = Math.max(6, Math.min(154, worldZ));
  }

  private cinematicTarget: { x: number; z: number } | null = null;

  // 终局水晶爆裂镜头：平滑拉近至被摧毁水晶并触发多波次水晶炸裂特效
  startNexusCinematic(worldX: number, worldZ: number, destroyedTeam: number): void {
    this.cameraLocked = false;
    this.cinematicTarget = {
      x: Math.max(6, Math.min(154, worldX)),
      z: Math.max(6, Math.min(154, worldZ)),
    };
    this.vfx.triggerNexusExplosion(worldX, worldZ, destroyedTeam);
  }

  clearCinematic(): void {
    this.cinematicTarget = null;
  }

  // 供全屏 3D 回放使用：点击 3D 场景中的任意英雄直接锁定其席位（返回 seat 0..9 或 -1）
  pickHeroSeatAtClientPos(clientX: number, clientY: number): number {
    const rect = this.renderer.domElement.getBoundingClientRect();
    const ndcX = ((clientX - rect.left) / rect.width) * 2 - 1;
    const ndcY = -((clientY - rect.top) / rect.height) * 2 + 1;
    this.raycaster.setFromCamera(new THREE.Vector2(ndcX, ndcY), this.camera);
    const hits = this.raycaster.intersectObject(this.pickableGroup, true);
    for (const hit of hits) {
      let cur: THREE.Object3D | null = hit.object;
      while (cur) {
        if (cur.userData && cur.userData.entityKind === 'hero' && typeof cur.userData.seat === 'number') {
          return cur.userData.seat;
        }
        cur = cur.parent;
      }
    }
    return -1;
  }

  // 从屏幕坐标拾取地面定点数坐标或敌方单位 entityId（含宽容度 2.2m 吸附，点击敌人/小兵/野怪/防御塔极易命中）
  pickAtClientPos(clientX: number, clientY: number, enemyOnlyTeam?: number, sim?: MobaSimulation | null): PickResult | null {
    const rect = this.renderer.domElement.getBoundingClientRect();
    const ndcX = ((clientX - rect.left) / rect.width) * 2 - 1;
    const ndcY = -((clientY - rect.top) / rect.height) * 2 + 1;
    this.raycaster.setFromCamera(new THREE.Vector2(ndcX, ndcY), this.camera);

    let hitEntityId = 0;
    let hitTeam = 0;

    // 1. 先检测精确 3D 网格碰撞（英雄/小兵/野怪/防御塔）
    const unitTargets: THREE.Object3D[] = [this.pickableGroup];
    this.props.turretVisuals.forEach((tv) => unitTargets.push(tv.group));
    const unitHits = this.raycaster.intersectObjects(unitTargets, true);
    for (const hit of unitHits) {
      let cur: THREE.Object3D | null = hit.object;
      while (cur) {
        if (cur.userData && cur.userData.entityId) {
          const team = Number(cur.userData.team ?? 0);
          if (enemyOnlyTeam === undefined || team !== enemyOnlyTeam) {
            hitEntityId = Number(cur.userData.entityId);
            hitTeam = team;
          }
          break;
        }
        cur = cur.parent;
      }
      if (hitEntityId > 0) {
        break;
      }
    }

    // 2. 检测地形交点 + 若未点中模型网格则对点击地面附近 2.2m 内可见敌人/小兵/野怪/防御塔做宽容吸附
    const groundHits = this.raycaster.intersectObject(this.terrain.groundMesh, false);
    if (groundHits.length > 0) {
      const pt = groundHits[0].point;
      const worldXFp = Math.round(Math.max(4000, Math.min(MAP_SIZE_FP - 4000, pt.x * 1000)));
      const worldZFp = Math.round(Math.max(4000, Math.min(MAP_SIZE_FP - 4000, pt.z * 1000)));

      if (hitEntityId === 0 && sim && enemyOnlyTeam !== undefined) {
        let bestDist = 2400; // 2.4m 点击宽容半径
        for (const h of sim.heroes) {
          if (!h.alive || h.team === enemyOnlyTeam) continue;
          if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, h.team, h.x, h.z, h.bushId, h.revealedUntilMs, sim.simTimeMs)) continue;
          const d = Math.hypot(h.x - worldXFp, h.z - worldZFp);
          if (d < bestDist) {
            bestDist = d;
            hitEntityId = h.entityId;
            hitTeam = h.team;
          }
        }
        if (hitEntityId === 0) {
          for (const m of sim.minions) {
            if (!m.alive || m.team === enemyOnlyTeam) continue;
            if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, m.team, m.x, m.z, m.bushId, m.revealedUntilMs, sim.simTimeMs)) continue;
            const d = Math.hypot(m.x - worldXFp, m.z - worldZFp);
            if (d < 2100 && d < bestDist) {
              bestDist = d;
              hitEntityId = m.entityId;
              hitTeam = m.team;
            }
          }
        }
        if (hitEntityId === 0) {
          for (const j of sim.jungles) {
            if (!j.alive || !sim.vision.isPointVisibleToTeam(this.viewerTeam, j.x, j.z)) continue;
            const d = Math.hypot(j.x - worldXFp, j.z - worldZFp);
            if (d < j.radiusFp + 1400 && d < bestDist + 1000) {
              bestDist = d;
              hitEntityId = j.entityId;
              hitTeam = 0;
            }
          }
        }
        if (hitEntityId === 0) {
          for (const t of sim.turrets) {
            if (!t.alive || t.team === enemyOnlyTeam || !sim.isTurretAttackable(t)) continue;
            const d = Math.hypot(t.x - worldXFp, t.z - worldZFp);
            if (d < t.radiusFp + 1600) {
              hitEntityId = t.entityId;
              hitTeam = t.team;
              break;
            }
          }
        }
      }

      return { worldXFp, worldZFp, hitEntityId, hitTeam };
    }
    return null;
  }

  renderFrame(
    sim: MobaSimulation,
    alpha: number,
    dtSec: number,
    onBanner?: (text: string, team?: number) => void,
  ): { hpBars: ProjectedHpBar[]; floatTexts: ProjectedFloatText[] } {
    this.elapsedSec += dtSec;

    // 1. 消费逻辑核本帧视觉事件（按己方视野过滤伤害飘字并突出主角受伤数值）
    if (sim.visualEvents.length > 0) {
      this.vfx.consumeSimEvents(sim.visualEvents, onBanner, {
        followSeat: this.viewerTeam === 0 ? -1 : this.followSeat,
        isVisibleAt: (xFp, zFp) => sim.vision.isPointVisibleToTeam(this.viewerTeam, xFp, zFp),
      });
      sim.visualEvents.length = 0;
    }

    // 2. 更新环境水面、阴影焦点跟踪、战争迷雾纹理与建筑/防御塔警戒圈/草丛
    this.env.update(this.elapsedSec, this.cameraFocusX, this.cameraFocusZ);
    this.terrain.updateFog(sim.vision.getGridForTeam(this.viewerTeam), this.elapsedSec);
    this.props.update(this.elapsedSec, sim.turrets, sim.heroes, this.viewerTeam, this.followSeat);
    this.vfx.syncProjectilesAndZones(sim.projectiles, sim.zones, sim.heroes, alpha);
    this.vfx.update(dtSec);

    // 终局水晶爆裂镜头平滑推进至被推毁水晶并微拉近视距
    if (this.cinematicTarget) {
      this.cameraFocusX += (this.cinematicTarget.x - this.cameraFocusX) * 0.15;
      this.cameraFocusZ += (this.cinematicTarget.z - this.cameraFocusZ) * 0.15;
      this.cameraZoom += (29 - this.cameraZoom) * 0.1;
    }

    // 3. 同步 10 位英雄 60fps 插值坐标、朝向、骨骼动画与视野可见性
    for (let i = 0; i < sim.heroes.length; i++) {
      const h = sim.heroes[i];
      const rig = this.heroRigs.get(h.entityId);
      if (!rig) {
        continue;
      }
      const wx = (h.prevX + (h.x - h.prevX) * alpha) / 1000;
      const wz = (h.prevZ + (h.z - h.prevZ) * alpha) / 1000;
      const wy = sampleTerrainHeightMeters(wx, wz);

      // 锁屏跟随目标席位（终局水晶镜头接管期间暂停英雄跟踪）
      if (this.cameraLocked && !this.cinematicTarget && h.seat === this.followSeat) {
        this.cameraFocusX += (wx - this.cameraFocusX) * 0.22;
        this.cameraFocusZ += (wz - this.cameraFocusZ) * 0.22;
      }

      const visibleToViewer =
        h.alive &&
        sim.vision.isUnitVisibleToTeam(this.viewerTeam, h.team, h.x, h.z, h.bushId, h.revealedUntilMs, sim.simTimeMs);
      if (!visibleToViewer) {
        rig.root.visible = false;
        continue;
      }
      rig.root.visible = true;
      rig.root.position.set(wx, wy, wz);
      const facingRad = (h.facingDeg10 / 10) * (Math.PI / 180);
      if (h.spinUntilMs > sim.simTimeMs) {
        rig.bodyGroup.rotation.y = this.elapsedSec * 16;
      } else {
        rig.bodyGroup.rotation.y = Math.atan2(Math.cos(facingRad), Math.sin(facingRad));
      }
      const isMoving = Math.abs(h.x - h.prevX) + Math.abs(h.z - h.prevZ) > 15;
      const stealthTranslucent = h.bushId > 0 && (this.viewerTeam === 0 || h.team === this.viewerTeam);
      animateHeroMeshRig(rig, h, this.elapsedSec, isMoving, stealthTranslucent, sim.simTimeMs);

      // 当有敌方单位进入主角普攻圈内时，普攻圈高亮变暖金色提示“点击即可普攻”
      if (rig.attackRangeRing) {
        const atkRangeFp = getHeroDef(h.heroId).attackRange + 1200;
        let enemyInRange = false;
        for (const eh of sim.heroes) {
          if (eh.alive && eh.team !== h.team && Math.hypot(eh.x - h.x, eh.z - h.z) <= atkRangeFp + eh.radiusFp) {
            enemyInRange = true;
            break;
          }
        }
        if (!enemyInRange) {
          for (const em of sim.minions) {
            if (em.alive && em.team !== h.team && Math.hypot(em.x - h.x, em.z - h.z) <= atkRangeFp + em.radiusFp) {
              enemyInRange = true;
              break;
            }
          }
        }
        const aMat = rig.attackRangeRing.material as THREE.MeshBasicMaterial;
        aMat.color.set(enemyInRange ? '#fde047' : '#7dd3fc');
        aMat.opacity = enemyInRange ? 0.62 : 0.36;
      }
    }

    // 4. 同步小兵骨骼网格与迈步/摆臂/车轮滚动/挥砍动画
    const activeMinions = new Set<number>();
    for (let i = 0; i < sim.minions.length; i++) {
      const m = sim.minions[i];
      if (!m.alive) {
        continue;
      }
      activeMinions.add(m.entityId);
      let rig = this.minionRigs.get(m.entityId);
      if (!rig) {
        rig = createMinionMesh(m);
        this.minionRigs.set(m.entityId, rig);
        this.pickableGroup.add(rig.root);
      }
      const visible = sim.vision.isUnitVisibleToTeam(this.viewerTeam, m.team, m.x, m.z, m.bushId, m.revealedUntilMs, sim.simTimeMs);
      rig.root.visible = visible;
      if (visible) {
        const wx = (m.prevX + (m.x - m.prevX) * alpha) / 1000;
        const wz = (m.prevZ + (m.z - m.prevZ) * alpha) / 1000;
        rig.root.position.set(wx, sampleTerrainHeightMeters(wx, wz), wz);
        const fRad = (m.facingDeg10 / 10) * (Math.PI / 180);
        rig.root.rotation.y = Math.atan2(Math.cos(fRad), Math.sin(fRad));
        const isMoving = Math.abs(m.x - m.prevX) + Math.abs(m.z - m.prevZ) > 10;
        animateMinionMeshRig(rig, m, this.elapsedSec, isMoving);
      }
    }
    this.minionRigs.forEach((rig, id) => {
      if (!activeMinions.has(id)) {
        this.pickableGroup.remove(rig.root);
        this.minionRigs.delete(id);
      }
    });

    // 5. 同步野怪与大小龙
    for (let i = 0; i < sim.jungles.length; i++) {
      const j = sim.jungles[i];
      const mesh = this.jungleMeshes.get(j.entityId);
      if (!mesh) {
        continue;
      }
      const visible = j.alive && sim.vision.isPointVisibleToTeam(this.viewerTeam, j.x, j.z);
      mesh.visible = visible;
      if (visible) {
        const wx = (j.prevX + (j.x - j.prevX) * alpha) / 1000;
        const wz = (j.prevZ + (j.z - j.prevZ) * alpha) / 1000;
        mesh.position.set(wx, sampleTerrainHeightMeters(wx, wz), wz);
        mesh.rotation.y = Math.sin(this.elapsedSec * 1.4 + j.campId) * 0.25;
      }
    }

    // 6. 同步召唤物（提伯斯火焰巨熊）
    const activeSummons = new Set<number>();
    for (let i = 0; i < sim.summons.length; i++) {
      const s = sim.summons[i];
      if (!s.alive) {
        continue;
      }
      activeSummons.add(s.entityId);
      let mesh = this.summonMeshes.get(s.entityId);
      if (!mesh) {
        mesh = createSummonMesh(s.team);
        this.summonMeshes.set(s.entityId, mesh);
        this.pickableGroup.add(mesh);
      }
      const wx = (s.prevX + (s.x - s.prevX) * alpha) / 1000;
      const wz = (s.prevZ + (s.z - s.prevZ) * alpha) / 1000;
      mesh.position.set(wx, sampleTerrainHeightMeters(wx, wz), wz);
    }
    this.summonMeshes.forEach((mesh, id) => {
      if (!activeSummons.has(id)) {
        this.pickableGroup.remove(mesh);
        this.summonMeshes.delete(id);
      }
    });

    this.applyCameraTransform();
    this.renderer.render(this.scene, this.camera);

    // 7. 计算屏幕投影血条与飘字（轻量化供 Vue HUD 覆盖层绘制）
    return this.projectOverlay(sim, alpha);
  }

  private applyCameraTransform(): void {
    const focusY = sampleTerrainHeightMeters(this.cameraFocusX, this.cameraFocusZ);
    // 经典 LOL 50° 俯视斜角
    const height = this.cameraZoom * 0.86;
    const zOffset = this.cameraZoom * 0.62;
    this.camera.position.set(this.cameraFocusX, focusY + height, this.cameraFocusZ + zOffset);
    this.camera.lookAt(this.cameraFocusX, focusY + 0.6, this.cameraFocusZ);
  }

  private projectOverlay(sim: MobaSimulation, alpha: number): { hpBars: ProjectedHpBar[]; floatTexts: ProjectedFloatText[] } {
    const w = this.container.clientWidth;
    const h = this.container.clientHeight;
    const hpBars: ProjectedHpBar[] = [];
    const floatTexts: ProjectedFloatText[] = [];

    const project = (wx: number, wy: number, wz: number): { x: number; y: number } | null => {
      this.projVec.set(wx, wy, wz);
      this.projVec.project(this.camera);
      if (this.projVec.z > 1 || this.projVec.z < -1) {
        return null;
      }
      const sx = (this.projVec.x * 0.5 + 0.5) * w;
      const sy = (-this.projVec.y * 0.5 + 0.5) * h;
      if (sx < -60 || sx > w + 60 || sy < -40 || sy > h + 40) {
        return null;
      }
      return { x: sx, y: sy };
    };

    // 可见小兵精简血条（先于英雄绘制，确保英雄血条层级始终在上方，方便精准补刀）
    for (const m of sim.minions) {
      if (!m.alive) {
        continue;
      }
      if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, m.team, m.x, m.z, m.bushId, m.revealedUntilMs, sim.simTimeMs)) {
        continue;
      }
      const wx = (m.prevX + (m.x - m.prevX) * alpha) / 1000;
      const wz = (m.prevZ + (m.z - m.prevZ) * alpha) / 1000;
      const heightOff = m.kind === 'super' ? 2.8 : m.kind === 'cannon' ? 2.0 : 2.3;
      const pos = project(wx, sampleTerrainHeightMeters(wx, wz) + heightOff, wz);
      if (pos) {
        hpBars.push({
          id: m.entityId,
          screenX: pos.x,
          screenY: pos.y,
          hpPct: Math.max(0, Math.min(100, (m.hp / Math.max(1, m.maxHp)) * 100)),
          shieldPct: 0,
          mpPct: 0,
          level: 0,
          label: '',
          team: m.team,
          isHero: false,
          isSelf: false,
          isTurret: false,
          isMinion: true,
          isBigMinion: m.kind === 'cannon' || m.kind === 'super',
        });
      }
    }

    // 英雄血条
    for (const hero of sim.heroes) {
      if (!hero.alive) {
        continue;
      }
      if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, hero.team, hero.x, hero.z, hero.bushId, hero.revealedUntilMs, sim.simTimeMs)) {
        continue;
      }
      const wx = (hero.prevX + (hero.x - hero.prevX) * alpha) / 1000;
      const wz = (hero.prevZ + (hero.z - hero.prevZ) * alpha) / 1000;
      const pos = project(wx, sampleTerrainHeightMeters(wx, wz) + 3.6, wz);
      if (pos) {
        hpBars.push({
          id: hero.entityId,
          screenX: pos.x,
          screenY: pos.y,
          hpPct: Math.max(0, Math.min(100, (hero.hp / Math.max(1, hero.maxHp)) * 100)),
          shieldPct: Math.min(100, (hero.shield / Math.max(1, hero.maxHp)) * 100),
          mpPct: Math.max(0, Math.min(100, (hero.mp / Math.max(1, hero.maxMp)) * 100)),
          level: hero.level,
          label: hero.seat === this.followSeat ? hero.nickname : getHeroDef(hero.heroId).name,
          team: hero.team,
          isHero: true,
          isSelf: hero.seat === this.followSeat,
          isTurret: false,
          bleedStacks: hero.bleedUntilMs > sim.simTimeMs ? hero.bleedStacks : 0,
          hasDeathMark: hero.deathMarkUntilMs > sim.simTimeMs,
          annieStacks: hero.heroId === 106 ? hero.passiveStacks : 0,
          noxianMight: hero.noxianMightUntilMs > sim.simTimeMs,
          statusTag:
            hero.stunUntilMs > sim.simTimeMs
              ? '💫 眩晕'
              : hero.silenceUntilMs > sim.simTimeMs
                ? '🔇 沉默'
                : hero.rootUntilMs > sim.simTimeMs
                  ? '⛓ 禁锢'
                  : hero.thornsUntilMs > sim.simTimeMs
                    ? '🔥 反伤'
                    : hero.heroId === 108 && hero.passiveStacks > 0
                      ? '⚡ 双连射'
                      : hero.focusBuffUntilMs > sim.simTimeMs
                        ? hero.heroId === 107
                          ? '🏹 专注'
                          : hero.heroId === 109
                            ? '🪨 顺劈'
                            : ''
                        : '',
        });
      }
    }

    // 防御塔与水晶血条（受伤或在视野内）
    for (const t of sim.turrets) {
      if (!t.alive) {
        continue;
      }
      const wx = t.x / 1000;
      const wz = t.z / 1000;
      const pos = project(wx, sampleTerrainHeightMeters(wx, wz) + (t.tier === 4 ? 6.8 : 8.8), wz);
      if (pos) {
        hpBars.push({
          id: t.entityId,
          screenX: pos.x,
          screenY: pos.y,
          hpPct: Math.max(0, Math.min(100, (t.hp / Math.max(1, t.maxHp)) * 100)),
          shieldPct: 0,
          mpPct: 0,
          level: t.tier,
          label: t.tier === 4 ? (t.team === 1 ? '蓝方水晶' : '红方水晶') : '防御塔',
          team: t.team,
          isHero: false,
          isSelf: false,
          isTurret: true,
          statusTag: t.tier === 4 && !sim.isTurretAttackable(t) ? '🛡 双门牙塔保护中' : '',
        });
      }
    }

    // 受伤野怪/大小龙血条
    for (const j of sim.jungles) {
      if (!j.alive || (j.hp >= j.maxHp && j.kind !== 'dragon' && j.kind !== 'baron')) {
        continue;
      }
      if (!sim.vision.isPointVisibleToTeam(this.viewerTeam, j.x, j.z)) {
        continue;
      }
      const wx = j.x / 1000;
      const wz = j.z / 1000;
      const pos = project(wx, sampleTerrainHeightMeters(wx, wz) + (j.kind === 'baron' ? 6.6 : 3.8), wz);
      if (pos) {
        hpBars.push({
          id: j.entityId,
          screenX: pos.x,
          screenY: pos.y,
          hpPct: Math.max(0, Math.min(100, (j.hp / Math.max(1, j.maxHp)) * 100)),
          shieldPct: 0,
          mpPct: 0,
          level: 0,
          label: j.name,
          team: 0,
          isHero: false,
          isSelf: false,
          isTurret: false,
        });
      }
    }

    for (const ft of this.vfx.floatingTexts) {
      const pos = project(ft.worldX, ft.worldY, ft.worldZ);
      if (pos) {
        floatTexts.push({
          id: ft.id,
          screenX: pos.x,
          screenY: pos.y,
          text: ft.text,
          color: ft.color,
          opacity: Math.max(0, 1 - ft.life / ft.maxLife),
          emphasis: ft.emphasis,
        });
      }
    }

    return { hpBars, floatTexts };
  }

  // 绘制右下角实时动态小地图（三路、河道、迷雾、防御塔、大小龙、10英雄与相机视锥白框）
  drawMinimap(canvas: HTMLCanvasElement, sim: MobaSimulation): void {
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      return;
    }
    const s = canvas.width;
    const toPx = (fp: number) => (fp / MAP_SIZE_FP) * s;

    ctx.fillStyle = '#182f1f';
    ctx.fillRect(0, 0, s, s);

    // 河道
    ctx.strokeStyle = '#1f5e73';
    ctx.lineWidth = s * 0.08;
    ctx.beginPath();
    ctx.moveTo(s * 0.11, s * 0.11);
    ctx.lineTo(s * 0.89, s * 0.89);
    ctx.stroke();

    // 三路兵线
    ctx.strokeStyle = '#5c6654';
    ctx.lineWidth = s * 0.05;
    ctx.beginPath();
    ctx.moveTo(s * 0.1, s * 0.88);
    ctx.lineTo(s * 0.1, s * 0.1);
    ctx.lineTo(s * 0.88, s * 0.1);
    ctx.moveTo(s * 0.12, s * 0.88);
    ctx.lineTo(s * 0.88, s * 0.12);
    ctx.moveTo(s * 0.12, s * 0.9);
    ctx.lineTo(s * 0.9, s * 0.9);
    ctx.lineTo(s * 0.9, s * 0.12);
    ctx.stroke();

    // 战争迷雾覆层
    const grid = sim.vision.getGridForTeam(this.viewerTeam);
    if (grid) {
      ctx.fillStyle = 'rgba(4, 10, 16, 0.52)';
      const step = 4;
      const cellPx = (s / VISION_GRID_SIZE) * step;
      for (let gz = 0; gz < VISION_GRID_SIZE; gz += step) {
        for (let gx = 0; gx < VISION_GRID_SIZE; gx += step) {
          if (grid[gz * VISION_GRID_SIZE + gx] === 0) {
            ctx.fillRect((gx / VISION_GRID_SIZE) * s, (gz / VISION_GRID_SIZE) * s, cellPx + 0.5, cellPx + 0.5);
          }
        }
      }
    }

    // 防御塔与水晶
    for (const t of sim.turrets) {
      if (!t.alive) {
        continue;
      }
      ctx.fillStyle = t.team === 1 ? '#38bdf8' : '#f87171';
      const r = t.tier === 4 ? 5.2 : 3.2;
      ctx.fillRect(toPx(t.x) - r / 2, toPx(t.z) - r / 2, r, r);
    }

    // 小龙/男爵图标
    for (const j of sim.jungles) {
      if (!j.alive || (j.kind !== 'dragon' && j.kind !== 'baron')) {
        continue;
      }
      ctx.fillStyle = j.kind === 'dragon' ? '#f97316' : '#c084fc';
      ctx.beginPath();
      ctx.arc(toPx(j.x), toPx(j.z), 4.2, 0, Math.PI * 2);
      ctx.fill();
    }

    // 存活可见小兵
    for (const m of sim.minions) {
      if (!m.alive) {
        continue;
      }
      if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, m.team, m.x, m.z, m.bushId, m.revealedUntilMs, sim.simTimeMs)) {
        continue;
      }
      ctx.fillStyle = m.team === 1 ? '#60a5fa' : '#fca5a5';
      ctx.fillRect(toPx(m.x) - 1, toPx(m.z) - 1, 2, 2);
    }

    // 10 名英雄圆点
    for (const h of sim.heroes) {
      if (!h.alive) {
        continue;
      }
      if (!sim.vision.isUnitVisibleToTeam(this.viewerTeam, h.team, h.x, h.z, h.bushId, h.revealedUntilMs, sim.simTimeMs)) {
        continue;
      }
      const px = toPx(h.x);
      const py = toPx(h.z);
      ctx.fillStyle = h.seat === this.followSeat ? '#fde047' : h.team === 1 ? '#0ea5e9' : '#ef4444';
      ctx.beginPath();
      ctx.arc(px, py, h.seat === this.followSeat ? 5.2 : 4.2, 0, Math.PI * 2);
      ctx.fill();
      ctx.strokeStyle = '#ffffff';
      ctx.lineWidth = h.seat === this.followSeat ? 1.8 : 1;
      ctx.stroke();
    }

    // 当前相机视锥白框
    const boxW = (this.cameraZoom * 1.15 / 160) * s;
    const boxH = (this.cameraZoom * 0.72 / 160) * s;
    const cx = (this.cameraFocusX / 160) * s;
    const cy = (this.cameraFocusZ / 160) * s;
    ctx.strokeStyle = 'rgba(255, 255, 255, 0.88)';
    ctx.lineWidth = 1.4;
    ctx.strokeRect(cx - boxW / 2, cy - boxH / 2, boxW, boxH);
  }

  dispose(): void {
    this.vfx.dispose();
    this.props.dispose();
    this.env.dispose();
    this.terrain.dispose();
    this.textures.dispose();
    this.renderer.dispose();
    if (this.renderer.domElement.parentElement === this.container) {
      this.container.removeChild(this.renderer.domElement);
    }
  }
}
