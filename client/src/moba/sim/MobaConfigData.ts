// 从 Luban 导出的前端 JSON 静态加载英雄/技能/装备配置，逻辑核与 UI 共用同一份配置真源

import heroJson from '../../config/json/tbmobaheroconfig.json';
import skillJson from '../../config/json/tbmobaskillconfig.json';
import itemJson from '../../config/json/tbmobaitemconfig.json';
import modeJson from '../../config/json/tbmobamodeconfig.json';

export interface MobaHeroDef {
  heroId: number;
  name: string;
  title: string;
  roleSlot: number;
  roleLabel: string;
  archetype: string;
  baseHp: number;
  hpPerLevel: number;
  baseMp: number;
  mpPerLevel: number;
  baseAd: number;
  adPerLevel: number;
  baseAp: number;
  apPerLevel: number;
  baseArmor: number;
  armorPerLevel: number;
  baseMr: number;
  mrPerLevel: number;
  moveSpeed: number;
  attackRange: number;
  attackIntervalMs: number;
  primaryColor: string;
  accentColor: string;
  weaponStyle: string;
  recItems: number[];
}

export interface MobaSkillDef {
  skillId: number;
  heroId: number;
  slot: number;
  keyName: string;
  name: string;
  desc: string;
  primitiveType: number;
  damageType: number;
  manaCost: number;
  cooldownMs: number;
  cooldownPerLevelMs: number;
  baseDamage: number;
  damagePerLevel: number;
  adRatioPct: number;
  apRatioPct: number;
  rangeFp: number;
  radiusFp: number;
  speedFp: number;
  ccType: number;
  ccDurationMs: number;
  effectParam1: number;
  effectParam2: number;
}

export interface MobaItemDef {
  itemId: number;
  name: string;
  price: number;
  ad: number;
  ap: number;
  hp: number;
  armor: number;
  mr: number;
  moveSpeed: number;
  attackSpeedPct: number;
  critPct: number;
  cdrPct: number;
  lifestealPct: number;
  armorPen: number;
  passiveTag: string;
  roleHint: string;
  desc: string;
  iconKey: string;
  sortOrder: number;
}

export interface MobaModeDef {
  modeId: number;
  name: string;
  desc: string;
  entryFeeBeans: number;
  winRewardBeans: number;
  dailyRewardLimit: number;
  scoreWinDelta: number;
  scoreLoseDelta: number;
  mvpBonusScore: number;
  pvpMinHumans: number;
  pvpBotFillTimeoutSec: number;
  enabled: boolean;
  sortOrder: number;
}

export const MOBA_HERO_LIST: MobaHeroDef[] = (heroJson as any[]).map((raw) => ({
  ...raw,
  recItems: String(raw.recItems || '')
    .split(',')
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0),
}));

export const MOBA_HERO_MAP: Record<number, MobaHeroDef> = {};
for (const h of MOBA_HERO_LIST) {
  MOBA_HERO_MAP[h.heroId] = h;
}

export const MOBA_SKILL_LIST: MobaSkillDef[] = skillJson as MobaSkillDef[];
export const MOBA_HERO_SKILLS_MAP: Record<number, MobaSkillDef[]> = {};
for (const s of MOBA_SKILL_LIST) {
  if (!MOBA_HERO_SKILLS_MAP[s.heroId]) {
    MOBA_HERO_SKILLS_MAP[s.heroId] = [];
  }
  MOBA_HERO_SKILLS_MAP[s.heroId].push(s);
}
for (const key of Object.keys(MOBA_HERO_SKILLS_MAP)) {
  MOBA_HERO_SKILLS_MAP[Number(key)].sort((a, b) => a.slot - b.slot);
}

export const MOBA_ITEM_LIST: MobaItemDef[] = (itemJson as MobaItemDef[]).slice().sort((a, b) => a.sortOrder - b.sortOrder);
export const MOBA_ITEM_MAP: Record<number, MobaItemDef> = {};
for (const it of MOBA_ITEM_LIST) {
  MOBA_ITEM_MAP[it.itemId] = it;
}

export const MOBA_MODE_LIST: MobaModeDef[] = (modeJson as MobaModeDef[]).slice().sort((a, b) => a.sortOrder - b.sortOrder);

export function getHeroDef(heroId: number): MobaHeroDef {
  return MOBA_HERO_MAP[heroId] ?? MOBA_HERO_LIST[0];
}

export function getHeroSkills(heroId: number): MobaSkillDef[] {
  return MOBA_HERO_SKILLS_MAP[heroId] ?? [];
}

export function getItemDef(itemId: number): MobaItemDef | undefined {
  return MOBA_ITEM_MAP[itemId];
}
