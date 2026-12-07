// 确定性五路智能 AI 大脑（上/野/中/射/辅 + 3 档难度 + 断线托管同源复用 + 严格遵守视野位图不隔草丛索敌）

import { DetRng } from './DetRng';
import { distFp, fpClamp, normalizeDirFp } from './FixedMath';
import { getHeroDef, getHeroSkills, getItemDef } from './MobaConfigData';
import {
  BLUE_FOUNTAIN,
  BLUE_NEXUS_POS,
  isInFountain,
  LANE_WAYPOINTS,
  MAP_SIZE_FP,
  RED_FOUNTAIN,
  RED_NEXUS_POS,
} from './MobaMapData';
import { HeroUnit, JungleUnit, MinionUnit, TurretUnit } from './MobaSimTypes';
import { MobaVisionSystem } from './MobaVisionSystem';

export interface BotBrainActions {
  simTimeMs: number;
  aiDifficulty: number; // 1=Easy 2=Normal 3=Hard
  rng: DetRng;
  vision: MobaVisionSystem;
  heroes: HeroUnit[];
  minions: MinionUnit[];
  jungles: JungleUnit[];
  turrets: TurretUnit[];
  isTurretAttackable: (turret: TurretUnit) => boolean;
  onLevelUpSkill: (hero: HeroUnit, slot: number) => void;
  onBuyItem: (hero: HeroUnit, itemId: number) => void;
  onCastSkill: (hero: HeroUnit, slot: number, tx: number, tz: number) => boolean;
  onCastSummoner: (hero: HeroUnit, slot: number, tx: number, tz: number) => boolean;
}

export function updateBotHeroAI(ctx: BotBrainActions, hero: HeroUnit): void {
  if (!hero.alive) {
    // 死亡期间自动泉水购装和加点
    autoLevelAndBuy(ctx, hero);
    return;
  }
  if (ctx.simTimeMs < hero.aiNextThinkMs) {
    return;
  }

  // 三档难度反应间隔（Easy=450ms, Normal=250ms, Hard=100ms）
  const thinkInterval = ctx.aiDifficulty === 1 ? 450 : ctx.aiDifficulty === 3 ? 100 : 250;
  hero.aiNextThinkMs = ctx.simTimeMs + thinkInterval;

  // 1. 升级自动加点与泉水自动买装
  autoLevelAndBuy(ctx, hero);

  // 2. 在泉水中等待回血至 85% 以上再出泉水
  if (isInFountain(hero.team, hero.x, hero.z) && hero.hp * 100 < hero.maxHp * 85) {
    hero.hasMoveTarget = false;
    hero.attackTargetEntityId = 0;
    return;
  }

  // 3. 残血保护（< 24% 血撤退或回城）
  const ownFountain = hero.team === 1 ? BLUE_FOUNTAIN : RED_FOUNTAIN;
  const enemyNexus = hero.team === 1 ? RED_NEXUS_POS : BLUE_NEXUS_POS;
  if (hero.hp * 100 < hero.maxHp * 24) {
    // 若有治疗术先放治疗
    if (hero.summonerCooldownMs[1] <= 0 && hero.summonerF === 2) {
      ctx.onCastSummoner(hero, 1, hero.x, hero.z);
    }
    const nearEnemyHero = findNearestVisibleEnemyHero(ctx, hero, 14_000);
    if (!nearEnemyHero) {
      if (!hero.recalling) {
        hero.recalling = true;
        hero.recallRemainingMs = 4000;
        hero.hasMoveTarget = false;
        hero.attackTargetEntityId = 0;
      }
      return;
    }
    // 往己方泉水撤退
    const retDir = normalizeDirFp(ownFountain.x - hero.x, ownFountain.z - hero.z);
    hero.recalling = false;
    hero.attackTargetEntityId = 0;
    hero.attackMove = false;
    hero.hasMoveTarget = true;
    hero.moveTargetX = fpClamp(hero.x + Math.trunc((retDir.nx * 9000) / 1000), 5000, MAP_SIZE_FP - 5000);
    hero.moveTargetZ = fpClamp(hero.z + Math.trunc((retDir.nz * 9000) / 1000), 5000, MAP_SIZE_FP - 5000);
    return;
  }

  if (hero.recalling) {
    return;
  }

  // 4. 避塔伤害：若处于敌方防御塔射程内且被塔锁定（或无友方小兵抗塔且非残血收割塔），一律朝己方泉水方向撤出塔外（绝不往塔后/敌方水晶方向逃窜）
  for (let i = 0; i < ctx.turrets.length; i++) {
    const t = ctx.turrets[i];
    if (!t.alive || t.team === hero.team || t.tier === 4) {
      continue;
    }
    if (distFp(hero.x, hero.z, t.x, t.z) <= t.rangeFp + 800) {
      const hasFriendlyMinionInTower = ctx.minions.some(
        (m) => m.alive && m.team === hero.team && distFp(m.x, m.z, t.x, t.z) <= t.rangeFp - 300,
      );
      const canFinishTurret = ctx.isTurretAttackable(t) && t.hp <= 450 && hero.hp * 100 >= hero.maxHp * 45;
      const shouldRetreat =
        (t.targetEntityId === hero.entityId && !canFinishTurret) ||
        (!hasFriendlyMinionInTower && !canFinishTurret);
      if (shouldRetreat) {
        // 严格朝己方泉水方向撤退到塔外安全位，彻底杜绝被推到敌方水晶背后卡死摆动
        const toOwnBase = normalizeDirFp(ownFountain.x - t.x, ownFountain.z - t.z);
        hero.hasMoveTarget = true;
        hero.attackMove = false;
        hero.attackTargetEntityId = 0;
        hero.moveTargetX = fpClamp(t.x + Math.trunc((toOwnBase.nx * (t.rangeFp + 3200)) / 1000), 5000, MAP_SIZE_FP - 5000);
        hero.moveTargetZ = fpClamp(t.z + Math.trunc((toOwnBase.nz * (t.rangeFp + 3200)) / 1000), 5000, MAP_SIZE_FP - 5000);
        return;
      }
    }
  }

  // 5. 辅助优先奶残血友军（星灵圣女 W / R）
  if (hero.heroId === 110) {
    const woundedAlly = findWoundedAlly(ctx, hero, 9500);
    if (woundedAlly && hero.skillCooldownMs[1] <= 0 && hero.skillLevels[1] > 0) {
      ctx.onCastSkill(hero, 1, woundedAlly.x, woundedAlly.z);
    }
    const criticalGlobalAlly = ctx.heroes.find((a) => a.alive && a.team === hero.team && a.hp * 100 < a.maxHp * 38);
    if (criticalGlobalAlly && hero.skillCooldownMs[3] <= 0 && hero.skillLevels[3] > 0) {
      ctx.onCastSkill(hero, 3, criticalGlobalAlly.x, criticalGlobalAlly.z);
    }
  }

  // 6. 战斗索敌（严格读取己方阵营确定性视野位图！）
  const heroDef = getHeroDef(hero.heroId);
  const engageRange = Math.max(heroDef.attackRange + 5500, 12_500);
  const enemyHero = findNearestVisibleEnemyHero(ctx, hero, engageRange);
  if (enemyHero) {
    // 尝试释放可用技能（Easy 难度技能带轻微随机偏移，Hard 难度精准施法）
    tryCastCombatSkill(ctx, hero, enemyHero.x, enemyHero.z);
    hero.attackTargetEntityId = enemyHero.entityId;
    hero.hasMoveTarget = false;
    return;
  }

  // 7. 打野槽位在前期（0~5min）优先刷己方野区 & 抢小龙
  if (hero.roleSlot === 2 && ctx.simTimeMs < 300_000) {
    const targetCamp = findBestJungleCamp(ctx, hero);
    if (targetCamp) {
      const d = distFp(hero.x, hero.z, targetCamp.x, targetCamp.z);
      if (d <= heroDef.attackRange + 3500) {
        tryCastCombatSkill(ctx, hero, targetCamp.x, targetCamp.z);
      }
      hero.attackTargetEntityId = targetCamp.entityId;
      hero.hasMoveTarget = false;
      return;
    }
  }

  // 8. 射程内有敌方小兵或可攻击防御塔/水晶，优先补刀/推塔/拆水晶
  const nearMinion = findNearestVisibleEnemyMinion(ctx, hero, 11_500);
  if (nearMinion) {
    if (ctx.aiDifficulty >= 2 && hero.mp * 100 > hero.maxMp * 50) {
      tryCastCombatSkill(ctx, hero, nearMinion.x, nearMinion.z);
    }
    hero.attackTargetEntityId = nearMinion.entityId;
    hero.hasMoveTarget = false;
    return;
  }

  // 按推进层级（外塔 -> 高地塔 -> 门牙塔 -> 水晶）锁定可攻击建筑
  let lane = hero.aiLane;
  if (ctx.simTimeMs >= 240_000 && (hero.roleSlot === 2 || hero.roleSlot === 5 || ctx.simTimeMs >= 360_000)) {
    lane = 2; // 中后期集结中推终结比赛
  }

  const nearTurret = findNearestAttackableTurret(ctx, hero, 18_500);
  if (nearTurret) {
    if (nearTurret.tier === 4) {
      // 敌方水晶已解除保护：全力集火摧毁水晶！
      hero.attackTargetEntityId = nearTurret.entityId;
      hero.hasMoveTarget = false;
      return;
    }
    const friendlyMinionNear = ctx.minions.some(
      (m) => m.alive && m.team === hero.team && distFp(m.x, m.z, nearTurret.x, nearTurret.z) <= nearTurret.rangeFp + 1200,
    );
    const canFinishLowTurret = nearTurret.hp <= 450 && hero.hp * 100 >= hero.maxHp * 45;
    if (friendlyMinionNear || canFinishLowTurret) {
      hero.attackTargetEntityId = nearTurret.entityId;
      hero.hasMoveTarget = false;
      return;
    }
    // 无小兵抗塔时，稳稳停在塔前己方泉水一侧等待下一波兵线，绝不越塔乱晃到水晶后面
    const toOwnBase = normalizeDirFp(ownFountain.x - nearTurret.x, ownFountain.z - nearTurret.z);
    const holdX = fpClamp(nearTurret.x + Math.trunc((toOwnBase.nx * (nearTurret.rangeFp + 2600)) / 1000), 5000, MAP_SIZE_FP - 5000);
    const holdZ = fpClamp(nearTurret.z + Math.trunc((toOwnBase.nz * (nearTurret.rangeFp + 2600)) / 1000), 5000, MAP_SIZE_FP - 5000);
    hero.attackTargetEntityId = 0;
    hero.attackMove = true;
    hero.hasMoveTarget = true;
    hero.moveTargetX = holdX;
    hero.moveTargetZ = holdZ;
    return;
  }

  // 9. 严格按推进层级（外塔 -> 高地塔 -> 门牙塔 -> 水晶）推进，绝不越过未摧毁的前置塔在敌方水晶处空转
  const pushTarget = findFrontlineAttackableStructure(ctx, hero, lane);
  if (pushTarget) {
    const distToTarget = distFp(hero.x, hero.z, pushTarget.x, pushTarget.z);
    const heroPastTarget =
      distFp(hero.x, hero.z, enemyNexus.x, enemyNexus.z) <
      distFp(pushTarget.x, pushTarget.z, enemyNexus.x, enemyNexus.z) + 4000;
    if (distToTarget <= 28_000 || heroPastTarget) {
      if (pushTarget.tier === 4) {
        hero.attackTargetEntityId = pushTarget.entityId;
        hero.hasMoveTarget = false;
        return;
      }
      const friendlyMinionNear = ctx.minions.some(
        (m) => m.alive && m.team === hero.team && distFp(m.x, m.z, pushTarget.x, pushTarget.z) <= pushTarget.rangeFp + 1200,
      );
      if (friendlyMinionNear) {
        hero.attackTargetEntityId = pushTarget.entityId;
        hero.hasMoveTarget = false;
        return;
      }
      const toOwnBase = normalizeDirFp(ownFountain.x - pushTarget.x, ownFountain.z - pushTarget.z);
      hero.attackTargetEntityId = 0;
      hero.attackMove = true;
      hero.hasMoveTarget = true;
      hero.moveTargetX = fpClamp(pushTarget.x + Math.trunc((toOwnBase.nx * (pushTarget.rangeFp + 2600)) / 1000), 5000, MAP_SIZE_FP - 5000);
      hero.moveTargetZ = fpClamp(pushTarget.z + Math.trunc((toOwnBase.nz * (pushTarget.rangeFp + 2600)) / 1000), 5000, MAP_SIZE_FP - 5000);
      return;
    }
  }

  const dest = pickLaneAdvancePoint(hero, lane, enemyNexus);
  hero.attackTargetEntityId = 0;
  hero.attackMove = true;
  hero.hasMoveTarget = true;
  hero.moveTargetX = dest.x;
  hero.moveTargetZ = dest.z;
}

function autoLevelAndBuy(ctx: BotBrainActions, hero: HeroUnit): void {
  // 自动加点：优先 R(3) > Q(0) > E(2) > W(1)
  while (hero.skillPoints > 0) {
    const order = [3, 0, 2, 1];
    let spent = false;
    for (let i = 0; i < order.length; i++) {
      const slot = order[i];
      const maxLv = slot === 3 ? Math.min(3, Math.trunc((hero.level - 1) / 3)) : Math.min(5, Math.trunc((hero.level + 1) / 2));
      if (slot === 3 && hero.level < 4) {
        continue;
      }
      if (hero.skillLevels[slot] < maxLv) {
        ctx.onLevelUpSkill(hero, slot);
        spent = true;
        break;
      }
    }
    if (!spent) {
      break;
    }
  }

  // 泉水或复活期间按推荐表买装
  if ((!hero.alive || isInFountain(hero.team, hero.x, hero.z)) && hero.items.length < 6) {
    const recItems = getHeroDef(hero.heroId).recItems;
    for (let i = 0; i < recItems.length; i++) {
      const itemId = recItems[i];
      if (hero.items.includes(itemId)) {
        continue;
      }
      const itemDef = getItemDef(itemId);
      if (itemDef && hero.gold >= itemDef.price) {
        ctx.onBuyItem(hero, itemId);
        break;
      }
    }
  }
}

function tryCastCombatSkill(ctx: BotBrainActions, hero: HeroUnit, tx: number, tz: number): void {
  const skills = getHeroSkills(hero.heroId);
  const d = distFp(hero.x, hero.z, tx, tz);
  // 优先尝试 R -> Q -> E -> W
  const slots = [3, 0, 2, 1];
  for (let i = 0; i < slots.length; i++) {
    const slot = slots[i];
    if (hero.skillLevels[slot] <= 0 || hero.skillCooldownMs[slot] > 0) {
      continue;
    }
    const sk = skills.find((s) => s.slot === slot);
    if (!sk || hero.mp < sk.manaCost) {
      continue;
    }
    // 寒冰 E 鹰击长空属于远距离探视野技能，AI 不往近身目标/小兵脚下乱放
    if (sk.skillId === 1073) {
      continue;
    }
    const maxCastRange = sk.rangeFp > 0 ? sk.rangeFp : Math.max(sk.radiusFp, 4500);
    if (d <= maxCastRange) {
      let aimX = tx;
      let aimZ = tz;
      if (ctx.aiDifficulty === 1) {
        // Easy 难度增加确定性小偏移
        aimX += ctx.rng.nextRange(-1800, 1800);
        aimZ += ctx.rng.nextRange(-1800, 1800);
      }
      if (ctx.onCastSkill(hero, slot, aimX, aimZ)) {
        return;
      }
    }
  }
}

function findNearestVisibleEnemyHero(ctx: BotBrainActions, hero: HeroUnit, maxRangeFp: number): HeroUnit | null {
  let best: HeroUnit | null = null;
  let bestDist = maxRangeFp;
  for (let i = 0; i < ctx.heroes.length; i++) {
    const other = ctx.heroes[i];
    if (!other.alive || other.team === hero.team) {
      continue;
    }
    // 绝不追杀站在敌方泉水内的敌人，避免钻进敌方基地深处卡死
    if (isInFountain(other.team, other.x, other.z)) {
      continue;
    }
    if (!ctx.vision.isUnitVisibleToTeam(hero.team, other.team, other.x, other.z, other.bushId, other.revealedUntilMs, ctx.simTimeMs)) {
      continue;
    }
    const d = distFp(hero.x, hero.z, other.x, other.z);
    if (d < bestDist) {
      bestDist = d;
      best = other;
    }
  }
  return best;
}

function findNearestVisibleEnemyMinion(ctx: BotBrainActions, hero: HeroUnit, maxRangeFp: number): MinionUnit | null {
  let best: MinionUnit | null = null;
  let bestScore = 1_000_000_000;
  for (let i = 0; i < ctx.minions.length; i++) {
    const m = ctx.minions[i];
    if (!m.alive || m.team === hero.team) {
      continue;
    }
    if (!ctx.vision.isUnitVisibleToTeam(hero.team, m.team, m.x, m.z, m.bushId, m.revealedUntilMs, ctx.simTimeMs)) {
      continue;
    }
    const d = distFp(hero.x, hero.z, m.x, m.z);
    if (d <= maxRangeFp) {
      // 优先残血小兵补尾刀
      const score = d + (m.hp < 120 ? -5000 : 0);
      if (score < bestScore) {
        bestScore = score;
        best = m;
      }
    }
  }
  return best;
}

function findNearestAttackableTurret(ctx: BotBrainActions, hero: HeroUnit, maxRangeFp: number): TurretUnit | null {
  let best: TurretUnit | null = null;
  let bestScore = Number.MAX_SAFE_INTEGER;
  for (let i = 0; i < ctx.turrets.length; i++) {
    const t = ctx.turrets[i];
    if (!t.alive || t.team === hero.team || !ctx.isTurretAttackable(t)) {
      continue;
    }
    const d = distFp(hero.x, hero.z, t.x, t.z);
    if (d <= maxRangeFp) {
      // 若水晶已可攻击则最高优先，其次按距离就近推进
      const score = t.tier === 4 ? d - 20_000 : d;
      if (score < bestScore) {
        bestScore = score;
        best = t;
      }
    }
  }
  return best;
}

function findFrontlineAttackableStructure(ctx: BotBrainActions, hero: HeroUnit, lane: number): TurretUnit | null {
  // 1. 若敌方水晶已解除门牙塔保护，直接以水晶为终极推进目标
  for (let i = 0; i < ctx.turrets.length; i++) {
    const t = ctx.turrets[i];
    if (t.alive && t.team !== hero.team && t.tier === 4 && ctx.isTurretAttackable(t)) {
      return t;
    }
  }
  // 2. 若任意一座门牙塔已开放，优先推离自己更近的门牙塔
  let bestBaseTurret: TurretUnit | null = null;
  let bestBaseDist = Number.MAX_SAFE_INTEGER;
  for (let i = 0; i < ctx.turrets.length; i++) {
    const t = ctx.turrets[i];
    if (t.alive && t.team !== hero.team && t.tier === 3 && ctx.isTurretAttackable(t)) {
      const d = distFp(hero.x, hero.z, t.x, t.z);
      if (d < bestBaseDist) {
        bestBaseDist = d;
        bestBaseTurret = t;
      }
    }
  }
  if (bestBaseTurret) {
    return bestBaseTurret;
  }
  // 3. 否则锁定本路最靠前的可攻击外塔/高地塔
  let bestLaneTurret: TurretUnit | null = null;
  for (let i = 0; i < ctx.turrets.length; i++) {
    const t = ctx.turrets[i];
    if (t.alive && t.team !== hero.team && t.lane === lane && ctx.isTurretAttackable(t)) {
      if (!bestLaneTurret || t.tier < bestLaneTurret.tier) {
        bestLaneTurret = t;
      }
    }
  }
  return bestLaneTurret;
}

function findBestJungleCamp(ctx: BotBrainActions, hero: HeroUnit): JungleUnit | null {
  let best: JungleUnit | null = null;
  let bestDist = 80_000;
  for (let i = 0; i < ctx.jungles.length; i++) {
    const camp = ctx.jungles[i];
    if (!camp.alive) {
      continue;
    }
    if (camp.kind === 'baron' && hero.level < 8) {
      continue;
    }
    if (camp.kind === 'dragon' && (hero.level < 5 || ctx.aiDifficulty === 1)) {
      continue;
    }
    const d = distFp(hero.x, hero.z, camp.x, camp.z);
    if (d < bestDist) {
      bestDist = d;
      best = camp;
    }
  }
  return best;
}

function findWoundedAlly(ctx: BotBrainActions, hero: HeroUnit, rangeFp: number): HeroUnit | null {
  let best: HeroUnit | null = null;
  let lowestPct = 75;
  for (let i = 0; i < ctx.heroes.length; i++) {
    const ally = ctx.heroes[i];
    if (!ally.alive || ally.team !== hero.team || ally.seat === hero.seat) {
      continue;
    }
    const pct = Math.trunc((ally.hp * 100) / Math.max(1, ally.maxHp));
    if (pct < lowestPct && distFp(hero.x, hero.z, ally.x, ally.z) <= rangeFp) {
      lowestPct = pct;
      best = ally;
    }
  }
  return best;
}

// 沿分路折线单调向前推进：将英雄投影到最近折线段上，再沿折线朝敌方水晶前移 18m，彻底杜绝来回折返卡死
function pickLaneAdvancePoint(hero: HeroUnit, lane: number, enemyNexus: { x: number; z: number }): { x: number; z: number } {
  const rawPts = LANE_WAYPOINTS[lane] ?? LANE_WAYPOINTS[2];
  const pts = hero.team === 1 ? rawPts : rawPts.slice().reverse();
  if (pts.length < 2) {
    return enemyNexus;
  }

  let bestSeg = 0;
  let bestT = 0; // 0..1000
  let bestDistSq = Number.MAX_SAFE_INTEGER;

  for (let i = 0; i < pts.length - 1; i++) {
    const ax = pts[i].x;
    const az = pts[i].z;
    const bx = pts[i + 1].x;
    const bz = pts[i + 1].z;
    const abx = bx - ax;
    const abz = bz - az;
    const abLenSq = abx * abx + abz * abz;
    let t = 0;
    if (abLenSq > 0) {
      const apx = hero.x - ax;
      const apz = hero.z - az;
      t = fpClamp(Math.trunc(((apx * abx + apz * abz) * 1000) / abLenSq), 0, 1000);
    }
    const px = ax + Math.trunc((abx * t) / 1000);
    const pz = az + Math.trunc((abz * t) / 1000);
    const dx = hero.x - px;
    const dz = hero.z - pz;
    const dSq = dx * dx + dz * dz;
    if (dSq < bestDistSq) {
      bestDistSq = dSq;
      bestSeg = i;
      bestT = t;
    }
  }

  // 从投影点出发，沿折线单调向前步进 18,000（18 米）
  let remain = 18_000;
  let seg = bestSeg;
  let curX = pts[seg].x + Math.trunc(((pts[seg + 1].x - pts[seg].x) * bestT) / 1000);
  let curZ = pts[seg].z + Math.trunc(((pts[seg + 1].z - pts[seg].z) * bestT) / 1000);

  while (seg < pts.length - 1) {
    const nextPt = pts[seg + 1];
    const segRemain = distFp(curX, curZ, nextPt.x, nextPt.z);
    if (segRemain >= remain) {
      const dir = normalizeDirFp(nextPt.x - curX, nextPt.z - curZ);
      return {
        x: fpClamp(curX + Math.trunc((dir.nx * remain) / 1000), 5000, MAP_SIZE_FP - 5000),
        z: fpClamp(curZ + Math.trunc((dir.nz * remain) / 1000), 5000, MAP_SIZE_FP - 5000),
      };
    }
    remain -= segRemain;
    curX = nextPt.x;
    curZ = nextPt.z;
    seg += 1;
  }
  return enemyNexus;
}
