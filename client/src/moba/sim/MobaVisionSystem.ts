// 80x80 确定性共享视野网格与草丛隐身/攻击显形系统（每格 2m x 2m，纯整数演算）

import { HeroUnit, MinionUnit, ProjectileUnit, SummonUnit, TurretUnit, ZoneUnit } from './MobaSimTypes';
import { MAP_SIZE_FP } from './MobaMapData';

export const VISION_GRID_SIZE = 80;
export const VISION_CELL_FP = MAP_SIZE_FP / VISION_GRID_SIZE; // 2000 (2m)

export const HERO_VISION_RADIUS_FP = 21_000;
export const MINION_VISION_RADIUS_FP = 12_000;
export const TURRET_VISION_RADIUS_FP = 18_000;
export const NEXUS_VISION_RADIUS_FP = 22_000;
export const SUMMON_VISION_RADIUS_FP = 13_000;

export class MobaVisionSystem {
  // 0 = 战争迷雾, 1 = 当前视野可见
  readonly blueGrid = new Uint8Array(VISION_GRID_SIZE * VISION_GRID_SIZE);
  readonly redGrid = new Uint8Array(VISION_GRID_SIZE * VISION_GRID_SIZE);

  // 记录各队当前占据的草丛 ID 集合（整数位掩码，支持最多 30 个草丛，纯整数零分配）
  private blueBushMask = 0;
  private redBushMask = 0;

  recompute(
    heroes: HeroUnit[],
    minions: MinionUnit[],
    turrets: TurretUnit[],
    zones: ZoneUnit[],
    summons: SummonUnit[],
    projectiles: ProjectileUnit[] = [],
  ): void {
    this.blueGrid.fill(0);
    this.redGrid.fill(0);
    this.blueBushMask = 0;
    this.redBushMask = 0;

    for (let i = 0; i < heroes.length; i++) {
      const h = heroes[i];
      if (!h.alive) {
        continue;
      }
      this.stampCircle(h.team === 1 ? this.blueGrid : this.redGrid, h.x, h.z, HERO_VISION_RADIUS_FP);
      if (h.bushId > 0 && h.bushId <= 30) {
        if (h.team === 1) {
          this.blueBushMask |= 1 << h.bushId;
        } else {
          this.redBushMask |= 1 << h.bushId;
        }
      }
    }

    for (let i = 0; i < minions.length; i++) {
      const m = minions[i];
      if (!m.alive) {
        continue;
      }
      this.stampCircle(m.team === 1 ? this.blueGrid : this.redGrid, m.x, m.z, MINION_VISION_RADIUS_FP);
      if (m.bushId > 0 && m.bushId <= 30) {
        if (m.team === 1) {
          this.blueBushMask |= 1 << m.bushId;
        } else {
          this.redBushMask |= 1 << m.bushId;
        }
      }
    }

    for (let i = 0; i < turrets.length; i++) {
      const t = turrets[i];
      if (!t.alive) {
        continue;
      }
      const radius = t.tier === 4 ? NEXUS_VISION_RADIUS_FP : TURRET_VISION_RADIUS_FP;
      this.stampCircle(t.team === 1 ? this.blueGrid : this.redGrid, t.x, t.z, radius);
    }

    for (let i = 0; i < summons.length; i++) {
      const s = summons[i];
      if (!s.alive) {
        continue;
      }
      this.stampCircle(s.team === 1 ? this.blueGrid : this.redGrid, s.x, s.z, SUMMON_VISION_RADIUS_FP);
    }

    // 寒冰 E 鹰眼等临时全图侦查视野（含飞行中冰鹰沿途实时照亮迷雾）
    for (let i = 0; i < zones.length; i++) {
      const z = zones[i];
      if (!z.alive || !z.revealVision) {
        continue;
      }
      this.stampCircle(z.team === 1 ? this.blueGrid : this.redGrid, z.x, z.z, z.radiusFp);
    }
    for (let i = 0; i < projectiles.length; i++) {
      const p = projectiles[i];
      if (!p.alive || p.skillId !== 1073) {
        continue;
      }
      this.stampCircle(p.team === 1 ? this.blueGrid : this.redGrid, p.x, p.z, 12_000);
    }
  }

  private stampCircle(grid: Uint8Array, cxFp: number, czFp: number, radiusFp: number): void {
    const cx = Math.trunc(cxFp / VISION_CELL_FP);
    const cz = Math.trunc(czFp / VISION_CELL_FP);
    const rCells = Math.trunc((radiusFp + VISION_CELL_FP - 1) / VISION_CELL_FP);
    const rSq = radiusFp * radiusFp;

    const minX = Math.max(0, cx - rCells);
    const maxX = Math.min(VISION_GRID_SIZE - 1, cx + rCells);
    const minZ = Math.max(0, cz - rCells);
    const maxZ = Math.min(VISION_GRID_SIZE - 1, cz + rCells);

    for (let gz = minZ; gz <= maxZ; gz++) {
      const cellCenterZ = gz * VISION_CELL_FP + 1000;
      const dz = cellCenterZ - czFp;
      const dzSq = dz * dz;
      const rowOffset = gz * VISION_GRID_SIZE;
      for (let gx = minX; gx <= maxX; gx++) {
        const cellCenterX = gx * VISION_CELL_FP + 1000;
        const dx = cellCenterX - cxFp;
        if (dx * dx + dzSq <= rSq) {
          grid[rowOffset + gx] = 1;
        }
      }
    }
  }

  isPointVisibleToTeam(team: number, xFp: number, zFp: number): boolean {
    if (team !== 1 && team !== 2) {
      return true; // 上帝视野
    }
    const gx = Math.max(0, Math.min(VISION_GRID_SIZE - 1, Math.trunc(xFp / VISION_CELL_FP)));
    const gz = Math.max(0, Math.min(VISION_GRID_SIZE - 1, Math.trunc(zFp / VISION_CELL_FP)));
    const grid = team === 1 ? this.blueGrid : this.redGrid;
    return grid[gz * VISION_GRID_SIZE + gx] === 1;
  }

  isUnitVisibleToTeam(
    viewerTeam: number,
    unitTeam: number,
    xFp: number,
    zFp: number,
    bushId: number,
    revealedUntilMs: number,
    simTimeMs: number,
  ): boolean {
    if (viewerTeam === 0 || viewerTeam === unitTeam) {
      return true;
    }
    if (revealedUntilMs > simTimeMs) {
      return true;
    }
    if (!this.isPointVisibleToTeam(viewerTeam, xFp, zFp)) {
      return false;
    }
    // 草丛隐身：单位在草丛内时，只有敌方同一草丛内有己方单位才可见
    if (bushId > 0 && bushId <= 30) {
      const viewerMask = viewerTeam === 1 ? this.blueBushMask : this.redBushMask;
      return (viewerMask & (1 << bushId)) !== 0;
    }
    return true;
  }

  getGridForTeam(team: number): Uint8Array | null {
    if (team === 1) {
      return this.blueGrid;
    }
    if (team === 2) {
      return this.redGrid;
    }
    return null;
  }
}
