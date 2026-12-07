// 纯整数定点数数学底座（SCALE = 1000，零浮点数三角函数/开方，确保跨浏览器逐比特一致）

export const FP_SCALE = 1000;
export const DT_MS = 50;
export const TICKS_PER_SEC = 20;

export function fpMul(a: number, b: number): number {
  return Math.trunc((a * b) / FP_SCALE);
}

export function fpDiv(a: number, b: number): number {
  if (b === 0) {
    return 0;
  }
  return Math.trunc((a * FP_SCALE) / b);
}

export function fpClamp(val: number, minVal: number, maxVal: number): number {
  if (val < minVal) {
    return minVal;
  }
  if (val > maxVal) {
    return maxVal;
  }
  return val;
}

export function fpAbs(v: number): number {
  return v < 0 ? -v : v;
}

// 确定性整数平方根（牛顿迭代，输入 >= 0 返回 floor(sqrt(n))）
export function isqrt(n: number): number {
  if (n <= 0) {
    return 0;
  }
  if (n < 4) {
    return 1;
  }
  let x = n;
  let y = Math.trunc((x + 1) / 2);
  // 加速大整数初始猜测
  if (n > 1_000_000) {
    let shift = 0;
    let t = n;
    while (t >= 65536) {
      t = Math.trunc(t / 65536);
      shift += 8;
    }
    while (t >= 4) {
      t = Math.trunc(t / 4);
      shift += 1;
    }
    x = 1 << (shift + 1);
    y = Math.trunc((x + Math.trunc(n / x)) / 2);
  }
  while (y < x) {
    x = y;
    y = Math.trunc((x + Math.trunc(n / x)) / 2);
  }
  return x;
}

export function distSqFp(x1: number, z1: number, x2: number, z2: number): number {
  const dx = x2 - x1;
  const dz = z2 - z1;
  return dx * dx + dz * dz;
}

export function distFp(x1: number, z1: number, x2: number, z2: number): number {
  const dx = x2 - x1;
  const dz = z2 - z1;
  return isqrt(dx * dx + dz * dz);
}

// 将向量 (dx, dz) 归一化为定点数单位向量（长度约为 FP_SCALE = 1000）
export function normalizeDirFp(dx: number, dz: number): { nx: number; nz: number; dist: number } {
  const dist = isqrt(dx * dx + dz * dz);
  if (dist <= 0) {
    return { nx: FP_SCALE, nz: 0, dist: 0 };
  }
  return {
    nx: Math.trunc((dx * FP_SCALE) / dist),
    nz: Math.trunc((dz * FP_SCALE) / dist),
    dist,
  };
}

// 纯整数 Bhaskara-I 预编译 3600 项 0.1° 精度正余弦表（绝对不调用原生 Math.sin/cos）
const SIN_TABLE = new Int32Array(3600);
const COS_TABLE = new Int32Array(3600);

function initTrigTables(): void {
  for (let d10 = 0; d10 < 3600; d10++) {
    let deg = d10;
    let sign = 1;
    if (deg >= 1800) {
      deg -= 1800;
      sign = -1;
    }
    // Bhaskara I: sin(x) ≈ 4*x*(180-x) / (40500 - x*(180-x)), 用 0.1° 整数扩大 100 倍
    const prod = deg * (1800 - deg);
    const num = 4 * prod * FP_SCALE;
    const den = 4050000 - prod;
    const val = den === 0 ? 0 : Math.trunc(num / den);
    SIN_TABLE[d10] = sign * fpClamp(val, 0, FP_SCALE);
  }
  for (let d10 = 0; d10 < 3600; d10++) {
    COS_TABLE[d10] = SIN_TABLE[(d10 + 900) % 3600];
  }
}
initTrigTables();

export function sinDeg10Fp(deg10: number): number {
  const idx = ((Math.trunc(deg10) % 3600) + 3600) % 3600;
  return SIN_TABLE[idx];
}

export function cosDeg10Fp(deg10: number): number {
  const idx = ((Math.trunc(deg10) % 3600) + 3600) % 3600;
  return COS_TABLE[idx];
}

// 纯整数 atan2 近似，返回 0..3599 (0.1° 精度)
export function atan2Deg10(dz: number, dx: number): number {
  if (dx === 0 && dz === 0) {
    return 0;
  }
  const ax = fpAbs(dx);
  const az = fpAbs(dz);
  const minV = ax < az ? ax : az;
  const maxV = ax < az ? az : ax;
  // ratio in [0..1000]
  const r = Math.trunc((minV * FP_SCALE) / maxV);
  // 45° * r - r*(1-r)*(0.2447 + 0.0663*r) -> 纯整数公式，最大误差 < 0.2°
  const oneMinusR = FP_SCALE - r;
  const corr = Math.trunc((r * oneMinusR * (245 + Math.trunc((66 * r) / FP_SCALE))) / (FP_SCALE * FP_SCALE));
  let angle = Math.trunc((450 * r) / FP_SCALE) + Math.trunc((corr * 573) / FP_SCALE);
  if (az > ax) {
    angle = 900 - angle;
  }
  if (dx < 0) {
    angle = 1800 - angle;
  }
  if (dz < 0) {
    angle = 3600 - angle;
  }
  return ((angle % 3600) + 3600) % 3600;
}

// 角度差（返回 -1800..1800）
export function angleDiffDeg10(a: number, b: number): number {
  let diff = ((a - b) % 3600 + 3600) % 3600;
  if (diff > 1800) {
    diff -= 3600;
  }
  return diff;
}

// 按整数护甲/魔抗计算承伤（经典 LOL 减伤公式：100 / (100 + res)）
export function applyResistDamage(rawDmg: number, resist: number): number {
  if (rawDmg <= 0) {
    return 0;
  }
  const effectiveResist = resist < -50 ? -50 : resist;
  if (effectiveResist >= 0) {
    return Math.max(1, Math.trunc((rawDmg * 100) / (100 + effectiveResist)));
  }
  return Math.max(1, Math.trunc((rawDmg * (100 - effectiveResist)) / 100));
}
