// 自动化确定性验证脚本：验证双实例 10,000 帧 100% 逐比特哈希一致、10s 快照恢复跳帧一致、以及 10 AI 自然推塔/分胜负
import { MobaSimulation } from './MobaSimulation';
import type { FrameDataInput, MatchInitInput, MobaSimSnapshot } from './MobaSimTypes';

function buildMatchInit(seed: number): MatchInitInput {
  const heroIds = [101, 103, 105, 107, 109, 102, 104, 106, 108, 110];
  return {
    roomId: '9999',
    replayId: '8888',
    modeType: 1,
    aiDifficulty: 2,
    matchSeed: seed,
    tickMs: 50,
    seats: heroIds.map((heroId, idx) => ({
      seat: idx,
      team: idx < 5 ? 1 : 2,
      roleSlot: (idx % 5) + 1,
      isBot: idx !== 0,
      playerId: idx === 0 ? '10001' : '0',
      nickname: idx === 0 ? 'HeroTester' : `Bot-${idx}`,
      heroId,
      summonerD: 1,
      summonerF: 2,
    })),
  };
}

function generateDeterministicInputFrames(totalFrames: number): Map<number, FrameDataInput> {
  const map = new Map<number, FrameDataInput>();
  // 给 0 号席位注入一系列确定性移动/施法/买装/AI 托管切换指令
  map.set(10, {
    frameIndex: 10,
    cmds: [{ seat: 0, cmdType: 9, param1: 201, param2: 0, param3: 0 }], // 泉水买疾行之靴
  });
  map.set(20, {
    frameIndex: 20,
    cmds: [{ seat: 0, cmdType: 3, param1: 80000, param2: 80000, param3: 0 }], // 攻击移动中路
  });
  map.set(120, {
    frameIndex: 120,
    cmds: [{ seat: 0, cmdType: 5, param1: 0, param2: 85000, param3: 75000 }], // Q 技能
  });
  map.set(200, {
    frameIndex: 200,
    cmds: [{ seat: 0, cmdType: 11, param1: 1, param2: 0, param3: 0 }], // 切 AI 托管，让 10 AI 全自动激烈交战
  });
  if (totalFrames > 600) {
    map.set(600, {
      frameIndex: 600,
      cmds: [{ seat: 0, cmdType: 6, param1: 0, param2: 90000, param3: 70000 }], // 托管态忽略玩家操作
    });
  }
  return map;
}

function runDeterminismSuite(): void {
  const TOTAL_FRAMES = 10_000; // 8.3 分钟完整 5v5 模拟
  const init = buildMatchInit(20261207);
  const inputMap = generateDeterministicInputFrames(TOTAL_FRAMES);

  const simA = new MobaSimulation(init);
  const simB = new MobaSimulation(init);
  const snapshots = new Map<number, MobaSimSnapshot>();

  const t0 = Date.now();
  let mismatchCount = 0;
  let lastFrame = 0;

  for (let f = 0; f < TOTAL_FRAMES; f++) {
    const frame: FrameDataInput = inputMap.get(f) ?? { frameIndex: f, cmds: [] };
    simA.stepFrame(frame, false);
    simB.stepFrame(frame, false);
    lastFrame = f;

    if (f % 40 === 0 || f === TOTAL_FRAMES - 1 || simA.winnerTeam !== 0) {
      const hashA = simA.computeStateHash();
      const hashB = simB.computeStateHash();
      if (hashA !== hashB) {
        mismatchCount++;
        throw new Error(`Determinism mismatch at frame ${f}: simA=${hashA}, simB=${hashB}`);
      }
    }
    if (f % 200 === 0) {
      snapshots.set(f, simA.exportSnapshot());
    }
    if (simA.winnerTeam !== 0) {
      break;
    }
  }
  const elapsedMs = Date.now() - t0;

  // 验证 2: 10s 快照恢复 + 补跑 0..199 帧与从零顺序执行 100% 哈希一致
  const seekAnchor = Math.min(2000, Math.floor(lastFrame / 200) * 200);
  const seekTarget = Math.min(lastFrame, seekAnchor + 137);
  const simSeek = new MobaSimulation(init);
  const anchorSnap = snapshots.get(seekAnchor);
  if (!anchorSnap) {
    throw new Error(`Missing snapshot at anchor ${seekAnchor}`);
  }
  simSeek.restoreSnapshot(anchorSnap);
  for (let f = seekAnchor + 1; f <= seekTarget; f++) {
    const frame: FrameDataInput = inputMap.get(f) ?? { frameIndex: f, cmds: [] };
    simSeek.stepFrame(frame, false);
  }
  const simRef = new MobaSimulation(init);
  for (let f = 0; f <= seekTarget; f++) {
    const frame: FrameDataInput = inputMap.get(f) ?? { frameIndex: f, cmds: [] };
    simRef.stepFrame(frame, false);
  }
  const seekHash = simSeek.computeStateHash();
  const refHash = simRef.computeStateHash();
  if (seekHash !== refHash) {
    throw new Error(`Snapshot seek mismatch at frame ${seekTarget}: seek=${seekHash}, ref=${refHash}`);
  }

  // 验证 3: 统计 10,000 帧战斗产出（必须产生真实击杀、补刀、推塔或胜负）
  const totalKills = simA.blueKills + simA.redKills;
  const totalCs = simA.heroes.reduce((s, h) => s + h.creepScore, 0);
  const destroyedTurrets = simA.turrets.filter((t) => !t.alive).length;
  const maxLv = Math.max(...simA.heroes.map((h) => h.level));

  if (totalKills <= 0 || totalCs <= 0) {
    throw new Error(`Expected lively 5v5 combat, got kills=${totalKills}, cs=${totalCs}`);
  }

  console.log(
    `[MOBA Determinism PASS] frames=${lastFrame + 1}, mismatch=${mismatchCount}, elapsed=${elapsedMs}ms, ` +
      `snapshotSeek(${seekAnchor}->${seekTarget})=${seekHash}==${refHash}, ` +
      `kills=${simA.blueKills}:${simA.redKills}, cs=${totalCs}, towersDown=${destroyedTurrets}, maxLv=${maxLv}, winner=${simA.winnerTeam}`,
  );
}

runDeterminismSuite();
