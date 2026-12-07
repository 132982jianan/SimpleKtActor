// 8 种模块化确定性技能原语 + 10 位英雄 40 个技能执行器 + 召唤师技能（闪现/治疗）

import {
  angleDiffDeg10,
  atan2Deg10,
  cosDeg10Fp,
  distFp,
  fpClamp,
  normalizeDirFp,
  sinDeg10Fp,
} from './FixedMath';
import { getHeroDef, getHeroSkills, MobaSkillDef } from './MobaConfigData';
import { findBushIdAt, MAP_SIZE_FP, resolveMapCollision } from './MobaMapData';
import { HeroUnit, JungleUnit, MinionUnit, ProjectileUnit, SimVisualEvent, SummonUnit, ZoneUnit } from './MobaSimTypes';

export interface SkillExecContext {
  frameIndex: number;
  simTimeMs: number;
  heroes: HeroUnit[];
  minions: MinionUnit[];
  jungles: JungleUnit[];
  summons: SummonUnit[];
  projectiles: ProjectileUnit[];
  zones: ZoneUnit[];
  allocEntityId: () => number;
  getHeroStats: (hero: HeroUnit) => { ad: number; ap: number; armor: number; mr: number; cdrPct: number; healBonusPct: number };
  dealDamageToHero: (attackerSeat: number, target: HeroUnit, rawDmg: number, dmgType: number, ccType: number, ccMs: number, skillId?: number) => boolean;
  dealDamageToMinion: (attackerSeat: number, target: MinionUnit, rawDmg: number, dmgType: number) => boolean;
  dealDamageToJungle: (attackerSeat: number, target: JungleUnit, rawDmg: number, dmgType: number) => boolean;
  healHero: (healerSeat: number, target: HeroUnit, amount: number) => void;
  pushEvent: (ev: SimVisualEvent) => void;
}

export function castHeroSkill(
  ctx: SkillExecContext,
  caster: HeroUnit,
  slot: number,
  targetX: number,
  targetZ: number,
): boolean {
  if (!caster.alive || slot < 0 || slot > 3) {
    return false;
  }
  if (caster.stunUntilMs > ctx.simTimeMs || caster.silenceUntilMs > ctx.simTimeMs) {
    return false;
  }
  const skillLevel = caster.skillLevels[slot];
  if (skillLevel <= 0) {
    return false;
  }
  if (caster.skillCooldownMs[slot] > 0) {
    return false;
  }

  const skills = getHeroSkills(caster.heroId);
  const skill = skills.find((s) => s.slot === slot);
  if (!skill) {
    return false;
  }
  if (caster.mp < skill.manaCost) {
    return false;
  }

  // 指向性锁定攻击技能（如诺克 R / 德玛 R / 影刃 R / 盲僧 R / 烈焰 Q）施放前先确认射程内存在目标，避免空放浪费 58 秒大招
  if (skill.primitiveType === 4 && skill.damageType !== 4) {
    const hasHeroTarget = ctx.heroes.some(
      (h) => h.alive && h.team !== caster.team && distFp(caster.x, caster.z, h.x, h.z) <= skill.rangeFp + 1500,
    );
    const hasMinionTarget =
      skill.slot !== 3 &&
      ctx.minions.some(
        (m) => m.alive && m.team !== caster.team && distFp(caster.x, caster.z, m.x, m.z) <= skill.rangeFp + 800,
      );
    const hasJungleTarget =
      skill.slot !== 3 &&
      ctx.jungles.some(
        (j) => j.alive && distFp(caster.x, caster.z, j.x, j.z) <= skill.rangeFp + 1200,
      );
    if (!hasHeroTarget && !hasMinionTarget && !hasJungleTarget) {
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'damage_text',
        x: caster.x,
        z: caster.z,
        color: '#fbbf24',
        text: `${skill.name}: 射程内无目标`,
      });
      return false;
    }
  }

  const stats = ctx.getHeroStats(caster);
  const cdrCap = fpClamp(stats.cdrPct + (caster.blueBuffUntilMs > ctx.simTimeMs ? 15 : 0), 0, 45);
  const baseCd = Math.max(1500, skill.cooldownMs - (skillLevel - 1) * skill.cooldownPerLevelMs);
  const actualCd = Math.max(1000, Math.trunc((baseCd * (100 - cdrCap)) / 100));

  caster.mp -= skill.manaCost;
  caster.skillCooldownMs[slot] = actualCd;
  caster.recalling = false;
  caster.castAnimMs = 300;
  caster.revealedUntilMs = Math.max(caster.revealedUntilMs, ctx.simTimeMs + 1500);

  // 烈焰萝莉被动：每 4 次技能下次攻击技能附带 1.25s 眩晕（未满 4 层时 Q 不自带眩晕，严格还原嗜火被动）
  let bonusStunMs = 0;
  if (caster.heroId === 106) {
    if (skill.damageType !== 4 && caster.passiveStacks >= 3) {
      caster.passiveStacks = 0;
      bonusStunMs = 1250;
    } else {
      caster.passiveStacks = Math.min(3, caster.passiveStacks + 1);
    }
  }
  // 圣枪游侠被动：释放技能强化下次双连射
  if (caster.heroId === 108) {
    caster.passiveStacks = 1;
  }

  const rawPower =
    skill.baseDamage +
    (skillLevel - 1) * skill.damagePerLevel +
    Math.trunc((stats.ad * skill.adRatioPct) / 100) +
    Math.trunc((stats.ap * skill.apRatioPct) / 100);

  const heroDef = getHeroDef(caster.heroId);
  const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
  if (dir.dist > 100) {
    caster.facingDeg10 = atan2Deg10(targetZ - caster.z, targetX - caster.x);
  }

  // 安妮 Q 仅在满层嗜火时触发眩晕，其余英雄按配置表 ccType
  const baseCcType = skill.skillId === 1061 ? 0 : skill.ccType;
  const baseCcMs = skill.skillId === 1061 ? 0 : skill.ccDurationMs;
  const ccType = bonusStunMs > 0 ? 2 : baseCcType;
  const ccMs = bonusStunMs > 0 ? Math.max(bonusStunMs, baseCcMs) : baseCcMs;

  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'skill_cast',
    x: caster.x,
    z: caster.z,
    x2: targetX,
    z2: targetZ,
    radiusFp: skill.radiusFp || 3000,
    facingDeg10: caster.facingDeg10,
    skillId: skill.skillId,
    color: heroDef.accentColor,
    text: skill.name,
    team: caster.team,
    seat: caster.seat,
    heroId: caster.heroId,
  });

  switch (skill.primitiveType) {
    case 1:
      execSelfBuff(ctx, caster, skill, rawPower, stats.healBonusPct);
      break;
    case 2:
      execLineProjectile(ctx, caster, skill, rawPower, dir.nx, dir.nz, ccType, ccMs, heroDef.accentColor);
      break;
    case 3:
      execConeFan(ctx, caster, skill, rawPower, ccType, ccMs, heroDef.accentColor);
      break;
    case 4:
      execTargetLock(ctx, caster, skill, rawPower, targetX, targetZ, ccType, ccMs, stats.healBonusPct, heroDef.accentColor);
      break;
    case 5:
      execAoeZone(ctx, caster, skill, rawPower, targetX, targetZ, ccType, ccMs, heroDef.accentColor);
      break;
    case 6:
      execDashBlink(ctx, caster, skill, rawPower, targetX, targetZ, ccType, ccMs, stats.healBonusPct, heroDef.accentColor);
      break;
    case 7:
      execSpinAura(ctx, caster, skill, rawPower, ccType, ccMs);
      break;
    case 8:
      execSummonUnit(ctx, caster, skill, rawPower, targetX, targetZ, ccType, ccMs, heroDef.accentColor);
      break;
    default:
      break;
  }
  return true;
}

export function castSummonerSkill(
  ctx: SkillExecContext,
  caster: HeroUnit,
  slot: number,
  targetX: number,
  targetZ: number,
): boolean {
  if (!caster.alive || (slot !== 0 && slot !== 1)) {
    return false;
  }
  if (caster.summonerCooldownMs[slot] > 0) {
    return false;
  }
  const spellId = slot === 0 ? caster.summonerD : caster.summonerF;
  if (spellId === 1) {
    // 闪现（可穿墙，8.5m，90s CD）
    if (caster.stunUntilMs > ctx.simTimeMs || caster.rootUntilMs > ctx.simTimeMs) {
      return false;
    }
    const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
    const jumpDist = Math.min(8500, dir.dist > 100 ? dir.dist : 8500);
    const destX = fpClamp(caster.x + Math.trunc((dir.nx * jumpDist) / 1000), 4500, MAP_SIZE_FP - 4500);
    const destZ = fpClamp(caster.z + Math.trunc((dir.nz * jumpDist) / 1000), 4500, MAP_SIZE_FP - 4500);
    const resolved = resolveMapCollision(destX, destZ, caster.radiusFp);
    const oldX = caster.x;
    const oldZ = caster.z;
    caster.x = resolved.x;
    caster.z = resolved.z;
    caster.prevX = resolved.x;
    caster.prevZ = resolved.z;
    caster.bushId = findBushIdAt(caster.x, caster.z);
    caster.recalling = false;
    caster.summonerCooldownMs[slot] = 90_000;
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'dash_trail',
      x: oldX,
      z: oldZ,
      x2: caster.x,
      z2: caster.z,
      radiusFp: 2400,
      color: '#fde047',
      text: '闪现',
      team: caster.team,
      seat: caster.seat,
    });
    return true;
  }

  // 治疗术（自身 + 最近受伤友军回血并加速 1.5s，75s CD + 翠绿治疗光柱脉冲特效）
  const healAmt = 150 + caster.level * 28;
  ctx.healHero(caster.seat, caster, healAmt);
  caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + 1500);
  caster.hastePct = Math.max(caster.hastePct, 30);
  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'buff_aura',
    x: caster.x,
    z: caster.z,
    radiusFp: 3200,
    color: '#4ade80',
    text: '治疗术',
  });

  let bestAlly: HeroUnit | null = null;
  let bestMissing = -1;
  for (let i = 0; i < ctx.heroes.length; i++) {
    const ally = ctx.heroes[i];
    if (!ally.alive || ally.team !== caster.team || ally.seat === caster.seat) {
      continue;
    }
    if (distFp(caster.x, caster.z, ally.x, ally.z) <= 10_000) {
      const missing = ally.maxHp - ally.hp;
      if (missing > bestMissing) {
        bestMissing = missing;
        bestAlly = ally;
      }
    }
  }
  if (bestAlly) {
    ctx.healHero(caster.seat, bestAlly, healAmt);
    bestAlly.hasteUntilMs = Math.max(bestAlly.hasteUntilMs, ctx.simTimeMs + 1500);
    bestAlly.hastePct = Math.max(bestAlly.hastePct, 30);
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'buff_aura',
      x: bestAlly.x,
      z: bestAlly.z,
      radiusFp: 2800,
      color: '#4ade80',
    });
  }
  caster.summonerCooldownMs[slot] = 75_000;
  return true;
}

function execSelfBuff(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  healBonusPct: number,
): void {
  // 星灵圣女 R 祈愿：全图瞬间治疗所有存活友军
  if (skill.skillId === 1104) {
    for (let i = 0; i < ctx.heroes.length; i++) {
      const ally = ctx.heroes[i];
      if (!ally.alive || ally.team !== caster.team) {
        continue;
      }
      const lowHpBonus = ally.hp * 100 < ally.maxHp * 40 ? 140 : 100;
      const amt = Math.trunc((rawPower * lowHpBonus * (100 + healBonusPct)) / 10000);
      ctx.healHero(caster.seat, ally, amt);
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'meteor_slam',
        x: ally.x,
        z: ally.z,
        radiusFp: 3200,
        color: '#fde047',
        skillId: skill.skillId,
      });
    }
    return;
  }

  // 光辉魔导 W 曲光屏障：给自身和周围友方加护盾
  if (skill.skillId === 1052) {
    const shieldAmt = Math.trunc((rawPower * (100 + healBonusPct)) / 100);
    for (let i = 0; i < ctx.heroes.length; i++) {
      const ally = ctx.heroes[i];
      if (!ally.alive || ally.team !== caster.team) {
        continue;
      }
      if (distFp(caster.x, caster.z, ally.x, ally.z) <= skill.rangeFp) {
        ally.shield = Math.max(ally.shield, shieldAmt);
        ally.shieldUntilMs = Math.max(ally.shieldUntilMs, ctx.simTimeMs + (skill.effectParam2 || 3000));
        ctx.pushEvent({
          frameIndex: ctx.frameIndex,
          kind: 'buff_aura',
          x: ally.x,
          z: ally.z,
          radiusFp: 2600,
          color: '#38bdf8',
          skillId: skill.skillId,
        });
      }
    }
    return;
  }

  const auraColor = skill.damageType === 4 ? '#38bdf8' : getHeroDef(caster.heroId).accentColor;
  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'buff_aura',
    x: caster.x,
    z: caster.z,
    radiusFp: 2800,
    color: auraColor,
    skillId: skill.skillId,
    text: skill.name,
  });

  if (skill.damageType === 4) {
    // 护盾 / 减伤 / 加速 / 反伤型 SelfBuff（德玛 W、烈焰 E）
    const shieldAmt = Math.trunc((rawPower * (100 + healBonusPct)) / 100);
    caster.shield = Math.max(caster.shield, shieldAmt);
    const dur = skill.effectParam2 || 3000;
    caster.shieldUntilMs = Math.max(caster.shieldUntilMs, ctx.simTimeMs + dur);
    if (skill.skillId === 1012) {
      caster.dmgReducePct = Math.max(caster.dmgReducePct, skill.effectParam1 || 30);
      caster.dmgReduceUntilMs = Math.max(caster.dmgReduceUntilMs, ctx.simTimeMs + dur);
    } else if (skill.skillId === 1063) {
      // 烈焰萝莉 E 熔岩护盾：移速提升 + 3 秒火焰反伤
      caster.hastePct = Math.max(caster.hastePct, skill.effectParam1 || 25);
      caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + dur);
      caster.thornsUntilMs = Math.max(caster.thornsUntilMs, ctx.simTimeMs + dur);
    } else if (skill.effectParam1 > 0) {
      caster.hastePct = Math.max(caster.hastePct, skill.effectParam1);
      caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + dur);
    }
  } else {
    // 强化普攻 / 持续攻速 / 顺劈护甲型 SelfBuff（德玛 Q、诺克 W、寒冰 Q、熔岩 W）
    const dur = skill.effectParam2 || 3000;
    if (skill.skillId === 1011) {
      // 德玛 Q 致命打击：立刻解除减速 + 重置普攻后摇 + 加速 2 秒 + 强化下次普攻沉默
      caster.slowUntilMs = 0;
      caster.attackCooldownMs = 0;
      caster.hastePct = Math.max(caster.hastePct, skill.effectParam1 || 35);
      caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + dur);
      caster.empoweredAttackUntilMs = Math.max(caster.empoweredAttackUntilMs, ctx.simTimeMs + 4000);
      caster.empoweredBonusDmg = Math.max(caster.empoweredBonusDmg, rawPower);
      caster.empoweredCcType = skill.ccType;
      caster.empoweredCcMs = skill.ccDurationMs;
    } else if (skill.skillId === 1022) {
      // 诺克 W 致残打击：重置普攻冷却（A-W 秒砍）+ 强力 50% 减速
      caster.attackCooldownMs = 0;
      caster.empoweredAttackUntilMs = Math.max(caster.empoweredAttackUntilMs, ctx.simTimeMs + 4000);
      caster.empoweredBonusDmg = Math.max(caster.empoweredBonusDmg, rawPower);
      caster.empoweredCcType = skill.ccType;
      caster.empoweredCcMs = skill.ccDurationMs;
    } else if (skill.skillId === 1071) {
      // 寒冰 Q 射手的专注：4 秒内持续 +40% 攻速，每次普攻均化作箭雨造成 120% 伤害
      caster.focusBuffUntilMs = Math.max(caster.focusBuffUntilMs, ctx.simTimeMs + dur);
      caster.hastePct = Math.max(caster.hastePct, 12);
      caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + dur);
    } else if (skill.skillId === 1092) {
      // 熔岩 W 雷霆拍击：重置普攻 + 4 秒内提升护甲并持续触发顺劈 AOE 普攻
      caster.attackCooldownMs = 0;
      caster.focusBuffUntilMs = Math.max(caster.focusBuffUntilMs, ctx.simTimeMs + dur);
      caster.empoweredAttackUntilMs = Math.max(caster.empoweredAttackUntilMs, ctx.simTimeMs + dur);
      caster.empoweredBonusDmg = Math.max(caster.empoweredBonusDmg, rawPower);
    } else {
      caster.empoweredAttackUntilMs = Math.max(caster.empoweredAttackUntilMs, ctx.simTimeMs + dur);
      caster.empoweredBonusDmg = Math.max(caster.empoweredBonusDmg, rawPower);
      caster.empoweredCcType = skill.ccType;
      caster.empoweredCcMs = skill.ccDurationMs;
    }
  }
}

function execLineProjectile(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  nx: number,
  nz: number,
  ccType: number,
  ccMs: number,
  color: string,
): void {
  // 瞬发贯穿激光类（光辉 R 终极闪光、圣枪 Q 透体圣光）
  if (skill.speedFp <= 0) {
    const endX = caster.x + Math.trunc((nx * skill.rangeFp) / 1000);
    const endZ = caster.z + Math.trunc((nz * skill.rangeFp) / 1000);
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'laser_beam',
      x: caster.x,
      z: caster.z,
      x2: endX,
      z2: endZ,
      radiusFp: skill.radiusFp || 2200,
      skillId: skill.skillId,
      color,
    });
    const halfWidth = skill.radiusFp;
    for (let i = 0; i < ctx.heroes.length; i++) {
      const h = ctx.heroes[i];
      if (!h.alive || h.team === caster.team) {
        continue;
      }
      if (pointNearSegment(h.x, h.z, caster.x, caster.z, nx, nz, skill.rangeFp, halfWidth + h.radiusFp)) {
        ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, ccType, ccMs, skill.skillId);
      }
    }
    for (let i = 0; i < ctx.minions.length; i++) {
      const m = ctx.minions[i];
      if (!m.alive || m.team === caster.team) {
        continue;
      }
      if (pointNearSegment(m.x, m.z, caster.x, caster.z, nx, nz, skill.rangeFp, halfWidth + m.radiusFp)) {
        ctx.dealDamageToMinion(caster.seat, m, rawPower, skill.damageType);
      }
    }
    for (let i = 0; i < ctx.jungles.length; i++) {
      const j = ctx.jungles[i];
      if (!j.alive) {
        continue;
      }
      if (pointNearSegment(j.x, j.z, caster.x, caster.z, nx, nz, skill.rangeFp, halfWidth + j.radiusFp)) {
        ctx.dealDamageToJungle(caster.seat, j, rawPower, skill.damageType);
      }
    }
    return;
  }

  // 圣枪游侠 R 圣枪洗礼：连续扇束倾泻 5 发高速圣光弹幕（视觉与爆发感拉满）
  if (skill.skillId === 1084) {
    const boltDmg = Math.max(20, Math.trunc(rawPower / 4));
    for (let k = -2; k <= 2; k++) {
      const sideX = -nz;
      const sideZ = nx;
      const lateral = k * 550;
      const back = Math.abs(k) * 750;
      ctx.projectiles.push({
        entityId: ctx.allocEntityId(),
        ownerEntityId: caster.entityId,
        ownerSeat: caster.seat,
        team: caster.team,
        kind: 'skill',
        skillId: skill.skillId,
        x: caster.x + Math.trunc((sideX * lateral - nx * back) / 1000),
        z: caster.z + Math.trunc((sideZ * lateral - nz * back) / 1000),
        prevX: caster.x,
        prevZ: caster.z,
        dirX: nx,
        dirZ: nz,
        speedFp: skill.speedFp || 28_000,
        radiusFp: 1200,
        remainingRangeFp: skill.rangeFp,
        targetEntityId: 0,
        damage: boltDmg,
        damageType: skill.damageType,
        ccType,
        ccDurationMs: ccMs,
        pierceLeft: 3,
        hitEntityIds: [],
        color: '#38bdf8',
        alive: true,
      });
    }
    return;
  }

  // 飞行直线弹道
  const pierce = skill.skillId === 1051 ? 2 : skill.skillId === 1031 ? 4 : 1;
  ctx.projectiles.push({
    entityId: ctx.allocEntityId(),
    ownerEntityId: caster.entityId,
    ownerSeat: caster.seat,
    team: caster.team,
    kind: 'skill',
    skillId: skill.skillId,
    x: caster.x,
    z: caster.z,
    prevX: caster.x,
    prevZ: caster.z,
    dirX: nx,
    dirZ: nz,
    speedFp: skill.speedFp,
    radiusFp: skill.radiusFp,
    remainingRangeFp: skill.rangeFp,
    targetEntityId: 0,
    damage: rawPower,
    damageType: skill.damageType,
    ccType,
    ccDurationMs: ccMs,
    pierceLeft: pierce,
    hitEntityIds: [],
    color,
    alive: true,
  });
}

function execConeFan(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  ccType: number,
  ccMs: number,
  color: string,
): void {
  const halfConeDeg10 = 420; // ±42° 扇形
  const rangeFp = skill.rangeFp;

  // 若为寒冰 W 万箭齐发，生成 7 支宽扇形发光寒冰箭阵
  if (skill.skillId === 1072) {
    for (let k = -3; k <= 3; k++) {
      const ang = caster.facingDeg10 + k * 105;
      ctx.projectiles.push({
        entityId: ctx.allocEntityId(),
        ownerEntityId: caster.entityId,
        ownerSeat: caster.seat,
        team: caster.team,
        kind: 'skill',
        skillId: skill.skillId,
        x: caster.x,
        z: caster.z,
        prevX: caster.x,
        prevZ: caster.z,
        dirX: cosDeg10Fp(ang),
        dirZ: sinDeg10Fp(ang),
        speedFp: skill.speedFp || 22_000,
        radiusFp: 1400,
        remainingRangeFp: rangeFp,
        targetEntityId: 0,
        damage: rawPower,
        damageType: skill.damageType,
        ccType,
        ccDurationMs: ccMs,
        pierceLeft: 1,
        hitEntityIds: [],
        color,
        alive: true,
      });
    }
    return;
  }

  // 瞬发扇形（诺克 E 无情铁手、烈焰 W 焚烧）：强烈 3D 扇形钩爪/烈焰波特效
  const isPullHook = skill.skillId === 1023 || ccType === 6;
  const effHalfCone = isPullHook ? 480 : halfConeDeg10; // 无情铁手 ±48° 宽扇形钩爪，贴近原版手感
  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'cone_wave',
    x: caster.x,
    z: caster.z,
    radiusFp: rangeFp,
    facingDeg10: caster.facingDeg10,
    skillId: skill.skillId,
    color,
    text: skill.name,
  });

  // 诺克 E 无情铁手：将前方锥形内所有敌人/小兵/野怪强力拽向自己身前 + 短暂浮空硬控 + 40% 强减速 + 猩红钩链拖曳特效！
  const pullTargetToCaster = (ux: number, uz: number, uRad: number): { x: number; z: number } => {
    const pullDir = normalizeDirFp(ux - caster.x, uz - caster.z);
    const destDist = Math.max(2000, caster.radiusFp + uRad + 350);
    return resolveMapCollision(
      caster.x + Math.trunc((pullDir.nx * destDist) / 1000),
      caster.z + Math.trunc((pullDir.nz * destDist) / 1000),
      uRad,
    );
  };

  for (let i = 0; i < ctx.heroes.length; i++) {
    const h = ctx.heroes[i];
    if (!h.alive || h.team === caster.team) {
      continue;
    }
    const d = distFp(caster.x, caster.z, h.x, h.z);
    if (d <= rangeFp + h.radiusFp) {
      const ang = atan2Deg10(h.z - caster.z, h.x - caster.x);
      if (d <= 2200 || Math.abs(angleDiffDeg10(ang, caster.facingDeg10)) <= effHalfCone) {
        if (isPullHook) {
          const oldX = h.x;
          const oldZ = h.z;
          const pullPos = pullTargetToCaster(h.x, h.z, h.radiusFp);
          h.x = pullPos.x;
          h.z = pullPos.z;
          h.hasMoveTarget = false;
          h.attackMove = false;
          h.recalling = false;
          // 原版无情铁手：强力拽至身前 + 0.45s 浮空硬直 + 1.5s 40% 减速
          h.stunUntilMs = Math.max(h.stunUntilMs, ctx.simTimeMs + 450);
          h.slowUntilMs = Math.max(h.slowUntilMs, ctx.simTimeMs + 1500);
          h.slowPct = Math.max(h.slowPct, skill.effectParam1 || 40);
          ctx.pushEvent({
            frameIndex: ctx.frameIndex,
            kind: 'dash_trail',
            x: oldX,
            z: oldZ,
            x2: h.x,
            z2: h.z,
            radiusFp: 1800,
            skillId: skill.skillId,
            color: '#ef4444',
          });
          ctx.pushEvent({
            frameIndex: ctx.frameIndex,
            kind: 'damage_text',
            x: h.x,
            z: h.z,
            color: '#fca5a5',
            text: '拽回!',
          });
          ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, 0, 0, skill.skillId);
        } else {
          ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, ccType, ccMs, skill.skillId);
        }
      }
    }
  }
  for (let i = 0; i < ctx.minions.length; i++) {
    const m = ctx.minions[i];
    if (!m.alive || m.team === caster.team) {
      continue;
    }
    const d = distFp(caster.x, caster.z, m.x, m.z);
    if (d <= rangeFp + m.radiusFp) {
      const ang = atan2Deg10(m.z - caster.z, m.x - caster.x);
      if (d <= 2200 || Math.abs(angleDiffDeg10(ang, caster.facingDeg10)) <= effHalfCone) {
        if (isPullHook) {
          const oldX = m.x;
          const oldZ = m.z;
          const pullPos = pullTargetToCaster(m.x, m.z, m.radiusFp);
          m.x = pullPos.x;
          m.z = pullPos.z;
          ctx.pushEvent({
            frameIndex: ctx.frameIndex,
            kind: 'dash_trail',
            x: oldX,
            z: oldZ,
            x2: m.x,
            z2: m.z,
            radiusFp: 1200,
            skillId: skill.skillId,
            color: '#ef4444',
          });
        }
        ctx.dealDamageToMinion(caster.seat, m, rawPower, skill.damageType);
      }
    }
  }
  for (let i = 0; i < ctx.jungles.length; i++) {
    const j = ctx.jungles[i];
    if (!j.alive) {
      continue;
    }
    const d = distFp(caster.x, caster.z, j.x, j.z);
    if (d <= rangeFp + j.radiusFp) {
      const ang = atan2Deg10(j.z - caster.z, j.x - caster.x);
      if (d <= 2600 || Math.abs(angleDiffDeg10(ang, caster.facingDeg10)) <= effHalfCone) {
        if (isPullHook && j.kind !== 'dragon' && j.kind !== 'baron') {
          const pullPos = pullTargetToCaster(j.x, j.z, j.radiusFp);
          j.x = pullPos.x;
          j.z = pullPos.z;
        }
        ctx.dealDamageToJungle(caster.seat, j, rawPower, skill.damageType);
      }
    }
  }
}

function execTargetLock(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  targetX: number,
  targetZ: number,
  ccType: number,
  ccMs: number,
  healBonusPct: number,
  color: string,
): void {
  // 星灵圣女 W 星之灌注：锁定最近受伤友军治疗
  if (skill.damageType === 4) {
    let bestAlly: HeroUnit | null = null;
    let bestDist = skill.rangeFp + 2000;
    for (let i = 0; i < ctx.heroes.length; i++) {
      const ally = ctx.heroes[i];
      if (!ally.alive || ally.team !== caster.team || ally.seat === caster.seat) {
        continue;
      }
      const d = distFp(caster.x, caster.z, ally.x, ally.z);
      if (d <= skill.rangeFp && distFp(targetX, targetZ, ally.x, ally.z) < bestDist) {
        bestDist = distFp(targetX, targetZ, ally.x, ally.z);
        bestAlly = ally;
      }
    }
    if (bestAlly) {
      const amt = Math.trunc((rawPower * (100 + healBonusPct)) / 100);
      ctx.healHero(caster.seat, bestAlly, amt);
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'dash_trail',
        x: caster.x,
        z: caster.z,
        x2: bestAlly.x,
        z2: bestAlly.z,
        radiusFp: 2400,
        color: '#4ade80',
        skillId: skill.skillId,
      });
    } else {
      ctx.healHero(caster.seat, caster, Math.trunc(rawPower * 0.7));
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'buff_aura',
        x: caster.x,
        z: caster.z,
        radiusFp: 2400,
        color: '#4ade80',
        skillId: skill.skillId,
      });
    }
    return;
  }

  // 在射程内找距离鼠标点最近的敌方英雄（次选小兵/野怪）
  let targetHero: HeroUnit | null = null;
  let bestHeroScore = 1_000_000_000;
  for (let i = 0; i < ctx.heroes.length; i++) {
    const h = ctx.heroes[i];
    if (!h.alive || h.team === caster.team) {
      continue;
    }
    if (distFp(caster.x, caster.z, h.x, h.z) <= skill.rangeFp + 1200) {
      const dToCursor = distFp(targetX, targetZ, h.x, h.z);
      if (dToCursor < bestHeroScore) {
        bestHeroScore = dToCursor;
        targetHero = h;
      }
    }
  }

  if (targetHero) {
    let finalDamage = rawPower;
    // 德玛西亚正义：附加目标已损生命 28% 真实斩杀伤
    if (skill.skillId === 1014) {
      finalDamage += Math.trunc(((targetHero.maxHp - targetHero.hp) * (skill.effectParam1 || 28)) / 100);
    }
    // 诺克 R 诺克萨斯断头台：每层流血 +20% 真实伤害（满 5 层双倍真伤！）+ 跃起落到目标身前跳劈
    if (skill.skillId === 1024) {
      const stacks = targetHero.bleedUntilMs > ctx.simTimeMs ? targetHero.bleedStacks : 0;
      finalDamage = Math.trunc((finalDamage * (100 + stacks * 20)) / 100);
      const jumpDir = normalizeDirFp(caster.x - targetHero.x, caster.z - targetHero.z);
      const landPos = resolveMapCollision(
        targetHero.x + Math.trunc((jumpDir.nx * 2200) / 1000),
        targetHero.z + Math.trunc((jumpDir.nz * 2200) / 1000),
        caster.radiusFp,
      );
      caster.x = landPos.x;
      caster.z = landPos.z;
    }
    // 影刃 R 禁奥义·瞬狱影杀：穿梭至目标正背后 + 挂上 2.5 秒死亡印记二段引爆！
    if (skill.skillId === 1034) {
      const passDir = normalizeDirFp(targetHero.x - caster.x, targetHero.z - caster.z);
      const oldX = caster.x;
      const oldZ = caster.z;
      const behind = resolveMapCollision(
        targetHero.x + Math.trunc((passDir.nx * 2400) / 1000),
        targetHero.z + Math.trunc((passDir.nz * 2400) / 1000),
        caster.radiusFp,
      );
      caster.x = behind.x;
      caster.z = behind.z;
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'dash_trail',
        x: oldX,
        z: oldZ,
        x2: caster.x,
        z2: caster.z,
        radiusFp: 2200,
        skillId: skill.skillId,
        color: '#ef4444',
      });
      // 2.5 秒后死亡印记自动在目标身上引爆（按目标已损生命+35%印记伤爆发）
      targetHero.deathMarkUntilMs = ctx.simTimeMs + 2500;
      ctx.zones.push({
        entityId: ctx.allocEntityId(),
        ownerEntityId: caster.entityId,
        ownerSeat: caster.seat,
        team: caster.team,
        skillId: 10349,
        x: targetHero.x,
        z: targetHero.z,
        radiusFp: 2600,
        delayMs: 2500,
        durationMs: 2650,
        tickIntervalMs: 1000,
        tickAccumMs: 0,
        damage: Math.trunc((rawPower * (skill.effectParam1 || 45)) / 100) + 95,
        damageType: 1,
        ccType: 0,
        ccDurationMs: 0,
        revealVision: false,
        followEntityId: targetHero.entityId,
        color: '#dc2626',
        triggered: false,
        alive: true,
      });
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'damage_text',
        x: targetHero.x,
        z: targetHero.z,
        color: '#ef4444',
        text: '死亡印记!',
      });
    }
    // 盲僧 R 猛龙摆尾：强力回旋踢击退 7.5m + 沿途保龄球撞击敌方全部击飞 1 秒！
    if (skill.skillId === 1044) {
      const kickDir = normalizeDirFp(targetHero.x - caster.x, targetHero.z - caster.z);
      const kickDist = skill.effectParam1 || 7500;
      const oldX = targetHero.x;
      const oldZ = targetHero.z;
      const kickPos = resolveMapCollision(
        targetHero.x + Math.trunc((kickDir.nx * kickDist) / 1000),
        targetHero.z + Math.trunc((kickDir.nz * kickDist) / 1000),
        targetHero.radiusFp,
      );
      targetHero.x = kickPos.x;
      targetHero.z = kickPos.z;
      targetHero.hasMoveTarget = false;
      targetHero.recalling = false;
      targetHero.stunUntilMs = Math.max(targetHero.stunUntilMs, ctx.simTimeMs + 800);
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'dash_trail',
        x: oldX,
        z: oldZ,
        x2: targetHero.x,
        z2: targetHero.z,
        radiusFp: 2400,
        skillId: skill.skillId,
        color: '#facc15',
      });
      // 沿途撞击到的其他敌方英雄全部击飞 1 秒并受到撞击伤
      for (let oi = 0; oi < ctx.heroes.length; oi++) {
        const other = ctx.heroes[oi];
        if (!other.alive || other.team === caster.team || other.entityId === targetHero.entityId) {
          continue;
        }
        if (pointNearSegment(other.x, other.z, oldX, oldZ, kickDir.nx, kickDir.nz, kickDist, 2400 + other.radiusFp)) {
          ctx.dealDamageToHero(caster.seat, other, finalDamage, 1, 5, skill.ccDurationMs || 1000, skill.skillId);
        }
      }
    }
    // 熔岩巨像 Q 地震碎片：偷取目标 25% 移速 2.5 秒（减速敌人同时给自身加速！）
    if (skill.skillId === 1091) {
      caster.hastePct = Math.max(caster.hastePct, skill.effectParam1 || 25);
      caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + (skill.ccDurationMs || 2500));
    }

    const effCcType = skill.skillId === 1044 ? 5 : ccType;
    const killed = ctx.dealDamageToHero(caster.seat, targetHero, finalDamage, skill.damageType, effCcType, ccMs, skill.skillId);
    // 诺克 R 命中若未击杀则同样叠加出血被动，击杀则刷新 80% 冷却；安妮 Q 击杀返还 50% CD 与蓝耗
    if (skill.skillId === 1024) {
      if (killed) {
        caster.skillCooldownMs[3] = Math.trunc((caster.skillCooldownMs[3] * 20) / 100);
      } else if (targetHero.alive) {
        const prev = targetHero.bleedUntilMs > ctx.simTimeMs ? targetHero.bleedStacks : 0;
        targetHero.bleedStacks = Math.min(5, prev + 1);
        targetHero.bleedUntilMs = ctx.simTimeMs + 5000;
        targetHero.bleedSourceSeat = caster.seat;
        if (targetHero.bleedStacks === 5) {
          caster.noxianMightUntilMs = ctx.simTimeMs + 5000;
        }
      }
    } else if (skill.skillId === 1061 && killed) {
      caster.skillCooldownMs[0] = Math.trunc(caster.skillCooldownMs[0] / 2);
      caster.mp = Math.min(caster.maxMp, caster.mp + skill.manaCost);
    }
    // 烈焰 Q / 熔岩 Q 等指向性法球技能额外喷射醒目连接光轨
    if (skill.slot !== 3) {
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'dash_trail',
        x: caster.x,
        z: caster.z,
        x2: targetHero.x,
        z2: targetHero.z,
        radiusFp: 2200,
        skillId: skill.skillId,
        color,
      });
    }
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: skill.slot === 3 ? 'sky_execute' : 'skill_hit',
      x: targetHero.x,
      z: targetHero.z,
      x2: caster.x,
      z2: caster.z,
      radiusFp: skill.radiusFp || 2800,
      skillId: skill.skillId,
      color,
      text: skill.name,
    });
    return;
  }

  // 若无英雄则打射程内最近敌方小兵（烈焰萝莉 Q 补刀返还 50% CD）
  let targetMinion: MinionUnit | null = null;
  let bestMinionDist = skill.rangeFp + 500;
  for (let i = 0; i < ctx.minions.length; i++) {
    const m = ctx.minions[i];
    if (!m.alive || m.team === caster.team) {
      continue;
    }
    const d = distFp(caster.x, caster.z, m.x, m.z);
    if (d < bestMinionDist) {
      bestMinionDist = d;
      targetMinion = m;
    }
  }
  if (targetMinion) {
    const killed = ctx.dealDamageToMinion(caster.seat, targetMinion, rawPower, skill.damageType);
    if (skill.skillId === 1061 && killed) {
      caster.skillCooldownMs[0] = Math.trunc(caster.skillCooldownMs[0] / 2);
      caster.mp = Math.min(caster.maxMp, caster.mp + skill.manaCost);
    }
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'skill_hit',
      x: targetMinion.x,
      z: targetMinion.z,
      radiusFp: 2200,
      skillId: skill.skillId,
      color,
    });
    return;
  }

  // 也支持对野怪施放非大招指向性技能
  for (let i = 0; i < ctx.jungles.length; i++) {
    const j = ctx.jungles[i];
    if (j.alive && distFp(caster.x, caster.z, j.x, j.z) <= skill.rangeFp + 1200) {
      ctx.dealDamageToJungle(caster.seat, j, rawPower, skill.damageType);
      ctx.pushEvent({
        frameIndex: ctx.frameIndex,
        kind: 'skill_hit',
        x: j.x,
        z: j.z,
        radiusFp: 2400,
        skillId: skill.skillId,
        color,
      });
      return;
    }
  }
}

function execAoeZone(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  targetX: number,
  targetZ: number,
  ccType: number,
  ccMs: number,
  color: string,
): void {
  let cx = caster.x;
  let cz = caster.z;
  if (skill.rangeFp > 0) {
    const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
    const clampedDist = Math.min(skill.rangeFp, dir.dist);
    cx = fpClamp(caster.x + Math.trunc((dir.nx * clampedDist) / 1000), 4000, MAP_SIZE_FP - 4000);
    cz = fpClamp(caster.z + Math.trunc((dir.nz * clampedDist) / 1000), 4000, MAP_SIZE_FP - 4000);
  }

  // 盲僧 E 天雷破 / 熔岩 E 大地震颤 / 星灵 Q 流星坠落：即刻爆发醒目 3D 震地/陨星特效
  if (skill.skillId === 1043 || skill.skillId === 1093 || skill.skillId === 1101) {
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'meteor_slam',
      x: cx,
      z: cz,
      radiusFp: skill.radiusFp || 4600,
      skillId: skill.skillId,
      color,
    });
  }

  // 寒冰 E 鹰击长空：发射全图飞行的冰晶猎鹰弹道（沿途开视野，抵达目标点后展开 5 秒侦查视野）
  if (skill.skillId === 1073) {
    const rawDist = distFp(caster.x, caster.z, targetX, targetZ);
    const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
    const flyDist = fpClamp(rawDist, 14_000, 140_000);
    ctx.projectiles.push({
      entityId: ctx.allocEntityId(),
      ownerEntityId: caster.entityId,
      ownerSeat: caster.seat,
      team: caster.team,
      kind: 'skill',
      skillId: 1073,
      x: caster.x,
      z: caster.z,
      prevX: caster.x,
      prevZ: caster.z,
      startX: caster.x,
      startZ: caster.z,
      initDistFp: flyDist,
      dirX: dir.nx,
      dirZ: dir.nz,
      speedFp: 24_000,
      radiusFp: 1200,
      remainingRangeFp: flyDist,
      targetEntityId: 0,
      damage: 0,
      damageType: 4,
      ccType: 0,
      ccDurationMs: 0,
      pierceLeft: 99,
      hitEntityIds: [],
      color: '#7dd3fc',
      alive: true,
    });
    return;
  }

  // 盲僧 E 天雷破：立即显形周围草丛内所有敌方单位 4 秒
  if (skill.skillId === 1043) {
    for (let i = 0; i < ctx.heroes.length; i++) {
      const h = ctx.heroes[i];
      if (h.alive && h.team !== caster.team && distFp(cx, cz, h.x, h.z) <= (skill.radiusFp || 4800) + h.radiusFp) {
        h.revealedUntilMs = Math.max(h.revealedUntilMs, ctx.simTimeMs + 4000);
      }
    }
  }

  const delayMs = skill.effectParam1 > 0 && skill.effectParam1 <= 1000 ? skill.effectParam1 : 0;
  ctx.zones.push({
    entityId: ctx.allocEntityId(),
    ownerEntityId: caster.entityId,
    ownerSeat: caster.seat,
    team: caster.team,
    skillId: skill.skillId,
    x: cx,
    z: cz,
    radiusFp: skill.radiusFp || 4500,
    delayMs,
    durationMs: skill.skillId === 1103 ? 1500 : delayMs + 250,
    tickIntervalMs: 1000,
    tickAccumMs: 0,
    damage: rawPower,
    damageType: skill.damageType,
    ccType,
    ccDurationMs: ccMs,
    revealVision: false,
    color,
    triggered: false,
    alive: true,
  });

  // 星灵圣女 E 星体结界：结界 1.35 秒结束时，对仍在圈内的敌人触发二段伤害与 1.2 秒禁锢！
  if (skill.skillId === 1103) {
    ctx.zones.push({
      entityId: ctx.allocEntityId(),
      ownerEntityId: caster.entityId,
      ownerSeat: caster.seat,
      team: caster.team,
      skillId: 11039,
      x: cx,
      z: cz,
      radiusFp: skill.radiusFp || 4400,
      delayMs: 1350,
      durationMs: 1550,
      tickIntervalMs: 1000,
      tickAccumMs: 0,
      damage: rawPower,
      damageType: 2,
      ccType: 4,
      ccDurationMs: skill.effectParam2 || 1200,
      revealVision: false,
      color: '#a855f7',
      triggered: false,
      alive: true,
    });
  }
}

function execDashBlink(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  targetX: number,
  targetZ: number,
  ccType: number,
  ccMs: number,
  healBonusPct: number,
  color: string,
): void {
  if (caster.rootUntilMs > ctx.simTimeMs && skill.skillId !== 1094) {
    return;
  }
  const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
  const dashDist = Math.min(skill.rangeFp || 8500, dir.dist > 200 ? dir.dist : skill.rangeFp || 8500);
  const rawX = fpClamp(caster.x + Math.trunc((dir.nx * dashDist) / 1000), 4500, MAP_SIZE_FP - 4500);
  const rawZ = fpClamp(caster.z + Math.trunc((dir.nz * dashDist) / 1000), 4500, MAP_SIZE_FP - 4500);
  const oldX = caster.x;
  const oldZ = caster.z;
  const resolved = resolveMapCollision(rawX, rawZ, caster.radiusFp);
  caster.x = resolved.x;
  caster.z = resolved.z;
  caster.bushId = findBushIdAt(caster.x, caster.z);

  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'dash_trail',
    x: oldX,
    z: oldZ,
    x2: caster.x,
    z2: caster.z,
    radiusFp: skill.radiusFp || 3200,
    skillId: skill.skillId,
    color,
  });

  // 影刃 W 影奥义·瞬步：位移后移速提升 30% 1.5s；圣枪 E 冷酷追击：重置普攻冷却实现 E-A 秒双射！
  if (skill.skillId === 1032) {
    caster.hastePct = Math.max(caster.hastePct, 30);
    caster.hasteUntilMs = Math.max(caster.hasteUntilMs, ctx.simTimeMs + (skill.effectParam2 || 1500));
  } else if (skill.skillId === 1083) {
    caster.attackCooldownMs = 0;
  }

  if (skill.damageType === 4) {
    // 盲僧 W 金钟罩：给自己及落点 4m 内最近友军同时套上护盾 + 少量回复（铁布衫）
    const shieldAmt = Math.trunc((rawPower * (100 + healBonusPct)) / 100);
    caster.shield = Math.max(caster.shield, shieldAmt);
    caster.shieldUntilMs = Math.max(caster.shieldUntilMs, ctx.simTimeMs + 3000);
    ctx.healHero(caster.seat, caster, Math.trunc(shieldAmt / 3));
    for (let i = 0; i < ctx.heroes.length; i++) {
      const ally = ctx.heroes[i];
      if (ally.alive && ally.team === caster.team && ally.seat !== caster.seat && distFp(caster.x, caster.z, ally.x, ally.z) <= 4500) {
        ally.shield = Math.max(ally.shield, shieldAmt);
        ally.shieldUntilMs = Math.max(ally.shieldUntilMs, ctx.simTimeMs + 3000);
        break;
      }
    }
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: 'buff_aura',
      x: caster.x,
      z: caster.z,
      radiusFp: 2800,
      color: '#fde047',
      skillId: skill.skillId,
    });
  } else if (rawPower > 0) {
    // 熔岩巨像 R 势不可挡 / 影刃 W / 圣枪 E 落点范围伤害与击飞（含野怪可抢龙）
    const radius = skill.radiusFp || 3600;
    for (let i = 0; i < ctx.heroes.length; i++) {
      const h = ctx.heroes[i];
      if (!h.alive || h.team === caster.team) {
        continue;
      }
      if (distFp(caster.x, caster.z, h.x, h.z) <= radius + h.radiusFp) {
        ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, ccType, ccMs, skill.skillId);
      }
    }
    for (let i = 0; i < ctx.minions.length; i++) {
      const m = ctx.minions[i];
      if (!m.alive || m.team === caster.team) {
        continue;
      }
      if (distFp(caster.x, caster.z, m.x, m.z) <= radius + m.radiusFp) {
        ctx.dealDamageToMinion(caster.seat, m, rawPower, skill.damageType);
      }
    }
    for (let i = 0; i < ctx.jungles.length; i++) {
      const j = ctx.jungles[i];
      if (!j.alive) {
        continue;
      }
      if (distFp(caster.x, caster.z, j.x, j.z) <= radius + j.radiusFp) {
        ctx.dealDamageToJungle(caster.seat, j, rawPower, skill.damageType);
      }
    }
    ctx.pushEvent({
      frameIndex: ctx.frameIndex,
      kind: skill.skillId === 1094 ? 'meteor_slam' : 'skill_hit',
      x: caster.x,
      z: caster.z,
      radiusFp: radius,
      skillId: skill.skillId,
      color,
    });
  }
}

function execSpinAura(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  ccType: number,
  ccMs: number,
): void {
  // 德玛 E 审判旋风（持续 2.5s 多段旋转）
  if (skill.skillId === 1013) {
    caster.spinUntilMs = ctx.simTimeMs + (skill.effectParam1 || 2500);
    caster.spinTickTimerMs = 0;
    caster.spinSkillLevel = caster.skillLevels[2];
    return;
  }
  // 瞬发自身环斩（影刃 E 鬼斩）
  const radius = skill.radiusFp || 4400;
  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'spin_slash',
    x: caster.x,
    z: caster.z,
    radiusFp: radius,
    skillId: skill.skillId,
    color: getHeroDef(caster.heroId).accentColor,
  });
  for (let i = 0; i < ctx.heroes.length; i++) {
    const h = ctx.heroes[i];
    if (!h.alive || h.team === caster.team) {
      continue;
    }
    if (distFp(caster.x, caster.z, h.x, h.z) <= radius + h.radiusFp) {
      ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, ccType, ccMs, skill.skillId);
    }
  }
  for (let i = 0; i < ctx.minions.length; i++) {
    const m = ctx.minions[i];
    if (!m.alive || m.team === caster.team) {
      continue;
    }
    if (distFp(caster.x, caster.z, m.x, m.z) <= radius + m.radiusFp) {
      ctx.dealDamageToMinion(caster.seat, m, rawPower, skill.damageType);
    }
  }
  for (let i = 0; i < ctx.jungles.length; i++) {
    const j = ctx.jungles[i];
    if (!j.alive) {
      continue;
    }
    if (distFp(caster.x, caster.z, j.x, j.z) <= radius + j.radiusFp) {
      ctx.dealDamageToJungle(caster.seat, j, rawPower, skill.damageType);
    }
  }
}

function execSummonUnit(
  ctx: SkillExecContext,
  caster: HeroUnit,
  skill: MobaSkillDef,
  rawPower: number,
  targetX: number,
  targetZ: number,
  ccType: number,
  ccMs: number,
  color: string,
): void {
  const dir = normalizeDirFp(targetX - caster.x, targetZ - caster.z);
  const d = Math.min(skill.rangeFp || 10_000, dir.dist);
  const sx = fpClamp(caster.x + Math.trunc((dir.nx * d) / 1000), 5000, MAP_SIZE_FP - 5000);
  const sz = fpClamp(caster.z + Math.trunc((dir.nz * d) / 1000), 5000, MAP_SIZE_FP - 5000);
  const resolved = resolveMapCollision(sx, sz, 1500);

  // 砸下瞬间造成大范围法伤与眩晕
  const radius = skill.radiusFp || 4800;
  for (let i = 0; i < ctx.heroes.length; i++) {
    const h = ctx.heroes[i];
    if (!h.alive || h.team === caster.team) {
      continue;
    }
    if (distFp(resolved.x, resolved.z, h.x, h.z) <= radius + h.radiusFp) {
      ctx.dealDamageToHero(caster.seat, h, rawPower, skill.damageType, ccType, ccMs, skill.skillId);
    }
  }
  for (let i = 0; i < ctx.minions.length; i++) {
    const m = ctx.minions[i];
    if (!m.alive || m.team === caster.team) {
      continue;
    }
    if (distFp(resolved.x, resolved.z, m.x, m.z) <= radius + m.radiusFp) {
      ctx.dealDamageToMinion(caster.seat, m, rawPower, skill.damageType);
    }
  }

  // 召唤火焰巨熊（持续 20s，自动追击与灼烧）+ 陨石烈焰冲击波
  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'meteor_slam',
    x: resolved.x,
    z: resolved.z,
    radiusFp: radius,
    skillId: skill.skillId,
    color: '#f97316',
  });
  ctx.summons.push({
    entityId: ctx.allocEntityId(),
    ownerEntityId: caster.entityId,
    ownerSeat: caster.seat,
    team: caster.team,
    name: '提伯斯',
    x: resolved.x,
    z: resolved.z,
    prevX: resolved.x,
    prevZ: resolved.z,
    facingDeg10: caster.facingDeg10,
    radiusFp: 1600,
    hp: 950 + caster.level * 160,
    maxHp: 950 + caster.level * 160,
    attack: 60 + caster.level * 12,
    burnDps: 35 + caster.level * 6,
    remainingMs: skill.effectParam1 || 20_000,
    attackCooldownMs: 0,
    burnTimerMs: 0,
    alive: true,
  });

  ctx.pushEvent({
    frameIndex: ctx.frameIndex,
    kind: 'skill_hit',
    x: resolved.x,
    z: resolved.z,
    radiusFp: radius,
    color,
  });
}

function pointNearSegment(
  px: number,
  pz: number,
  sx: number,
  sz: number,
  nx: number,
  nz: number,
  lenFp: number,
  maxPerpFp: number,
): boolean {
  const vx = px - sx;
  const vz = pz - sz;
  const proj = Math.trunc((vx * nx + vz * nz) / 1000);
  if (proj < -1000 || proj > lenFp + 1000) {
    return false;
  }
  const perp = Math.abs(Math.trunc((vx * nz - vz * nx) / 1000));
  return perp <= maxPerpFp;
}
