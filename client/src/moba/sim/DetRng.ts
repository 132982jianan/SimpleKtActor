// Mulberry32 确定性伪随机数生成器（纯 32 位位运算，跨平台/跨引擎逐比特一致）

export class DetRng {
  private state: number;

  constructor(seed: number) {
    this.state = (seed >>> 0) || 0x6d2b79f5;
  }

  getState(): number {
    return this.state >>> 0;
  }

  setState(nextState: number): void {
    this.state = nextState >>> 0;
  }

  // 返回无符号 32 位整数 [0, 0xFFFFFFFF]
  nextU32(): number {
    let t = (this.state = (this.state + 0x6d2b79f5) | 0);
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return (t ^ (t >>> 14)) >>> 0;
  }

  // 返回 [0, bound) 整数
  nextInt(bound: number): number {
    if (bound <= 1) {
      return 0;
    }
    return this.nextU32() % bound;
  }

  // 返回 [min, max] 含端点整数
  nextRange(min: number, max: number): number {
    if (max <= min) {
      return min;
    }
    return min + this.nextInt(max - min + 1);
  }

  // 百分比概率判定（0..100）
  chancePct(pct: number): boolean {
    if (pct <= 0) {
      return false;
    }
    if (pct >= 100) {
      return true;
    }
    return this.nextInt(100) < pct;
  }
}
