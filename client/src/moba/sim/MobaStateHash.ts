// FNV-1a 32-bit 确定性逻辑核状态哈希计算器（每 2 秒上报服务端用于跨端一致性抽检）

import { HeroUnit, TurretUnit } from './MobaSimTypes';

const FNV_OFFSET_BASIS = 0x811c9dc5;
const FNV_PRIME = 0x01000193;

function mixInt(hash: number, value: number): number {
  let h = hash ^ (value & 0xff);
  h = Math.imul(h, FNV_PRIME) >>> 0;
  h = h ^ ((value >>> 8) & 0xff);
  h = Math.imul(h, FNV_PRIME) >>> 0;
  h = h ^ ((value >>> 16) & 0xff);
  h = Math.imul(h, FNV_PRIME) >>> 0;
  h = h ^ ((value >>> 24) & 0xff);
  h = Math.imul(h, FNV_PRIME) >>> 0;
  return h;
}

export function computeMobaStateHash(
  frameIndex: number,
  rngState: number,
  heroes: HeroUnit[],
  turrets: TurretUnit[],
): number {
  let h = FNV_OFFSET_BASIS;
  h = mixInt(h, frameIndex | 0);
  h = mixInt(h, rngState >>> 0);

  for (let i = 0; i < heroes.length; i++) {
    const hero = heroes[i];
    h = mixInt(h, hero.seat);
    h = mixInt(h, hero.x | 0);
    h = mixInt(h, hero.z | 0);
    h = mixInt(h, hero.hp | 0);
    h = mixInt(h, hero.gold | 0);
    h = mixInt(h, hero.level | 0);
    h = mixInt(h, hero.kills | 0);
    h = mixInt(h, hero.deaths | 0);
  }

  for (let i = 0; i < turrets.length; i++) {
    const t = turrets[i];
    h = mixInt(h, t.hp | 0);
  }

  return h >>> 0;
}
