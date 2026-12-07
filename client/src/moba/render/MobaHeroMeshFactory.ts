// 10 位高辨识度专属 3D 英雄定制建模（各自独立体型、服饰剪影、背部标志物与超大专属武器）+ 4 类小兵 + 6 类野怪工厂

import * as THREE from 'three';
import { getHeroDef } from '../sim/MobaConfigData';
import { HeroUnit, JungleUnit, MinionUnit } from '../sim/MobaSimTypes';

export interface HeroMeshRig {
  root: THREE.Group;
  bodyGroup: THREE.Group;
  capeMesh?: THREE.Object3D;
  orbitGroup?: THREE.Group;
  leftArm: THREE.Group;
  rightArm: THREE.Group;
  leftLeg: THREE.Group;
  rightLeg: THREE.Group;
  selectionRing: THREE.Mesh;
  attackRangeRing?: THREE.Mesh;
  facingArrow: THREE.Mesh;
  shieldDome: THREE.Mesh;
  empowerHalo: THREE.Mesh;
  recallGroup: THREE.Group;
  stunStars: THREE.Group;
  rootCage: THREE.Mesh;
  buffRing: THREE.Mesh;
  bleedGroup: THREE.Group;
  bleedDrops: THREE.Mesh[];
  materials: THREE.MeshStandardMaterial[];
}

export function createHeroMeshRig(hero: HeroUnit, isSelf = false): HeroMeshRig {
  const def = getHeroDef(hero.heroId);
  const root = new THREE.Group();
  root.userData = { entityId: hero.entityId, entityKind: 'hero', team: hero.team, seat: hero.seat };

  const bodyGroup = new THREE.Group();
  root.add(bodyGroup);

  const materials: THREE.MeshStandardMaterial[] = [];
  const mkMat = (opts: THREE.MeshStandardMaterialParameters): THREE.MeshStandardMaterial => {
    const m = new THREE.MeshStandardMaterial({ ...opts, transparent: true, opacity: 1 });
    materials.push(m);
    return m;
  };

  const primaryMat = mkMat({ color: def.primaryColor, roughness: 0.4, metalness: 0.28 });
  const accentMat = mkMat({
    color: def.accentColor,
    emissive: def.accentColor,
    emissiveIntensity: 0.45,
    roughness: 0.25,
    metalness: 0.65,
  });
  const metalMat = mkMat({ color: '#dbe4ee', roughness: 0.26, metalness: 0.82 });
  const darkMat = mkMat({ color: '#1e293b', roughness: 0.68, metalness: 0.2 });
  const skinMat = mkMat({
    color: hero.heroId === 108 ? '#8d5b3c' : hero.heroId === 104 ? '#dfa87f' : '#f5cba7',
    roughness: 0.6,
  });
  const whiteMat = mkMat({ color: '#f8fafc', roughness: 0.45, metalness: 0.15 });
  const goldMat = mkMat({ color: '#fbbf24', emissive: '#b45309', emissiveIntensity: 0.3, roughness: 0.24, metalness: 0.82 });

  let leftArm = new THREE.Group();
  let rightArm = new THREE.Group();
  let leftLeg = new THREE.Group();
  let rightLeg = new THREE.Group();
  let capeMesh: THREE.Object3D | undefined;
  let orbitGroup: THREE.Group | undefined;

  const mkLimb = (x: number, y: number, rTop: number, rBot: number, len: number, mat: THREE.Material, bootMat?: THREE.Material) => {
    const g = new THREE.Group();
    g.position.set(x, y, 0);
    const seg = new THREE.Mesh(new THREE.CylinderGeometry(rTop, rBot, len, 10), mat);
    seg.position.y = -len * 0.5;
    seg.castShadow = true;
    g.add(seg);
    if (bootMat) {
      const tip = new THREE.Mesh(new THREE.CylinderGeometry(rBot * 1.05, rBot * 1.2, len * 0.42, 10), bootMat);
      tip.position.set(0, -len * 0.82, 0.04);
      tip.castShadow = true;
      g.add(tip);
    }
    return g;
  };

  switch (hero.heroId) {
    // ==================== 101 德玛剑卫：宽肩圣骑士 + 巨大方形金边堡垒护肩 + 宽刃大宝剑 ====================
    case 101: {
      bodyGroup.scale.setScalar(1.12);
      const chest = new THREE.Mesh(new THREE.CylinderGeometry(0.66, 0.42, 1.08, 12), primaryMat);
      chest.position.y = 1.6;
      chest.scale.set(1.1, 1, 0.78);
      chest.castShadow = true;
      const chestGold = new THREE.Mesh(new THREE.BoxGeometry(0.75, 0.58, 0.58), goldMat);
      chestGold.position.set(0, 1.72, 0.08);
      const skirt = new THREE.Mesh(new THREE.CylinderGeometry(0.45, 0.64, 0.54, 8), whiteMat);
      skirt.position.y = 0.86;
      // 标志性超大方厚蓝金堡垒护肩
      const pauldronL = new THREE.Mesh(new THREE.BoxGeometry(0.62, 0.52, 0.68), primaryMat);
      pauldronL.position.set(-0.82, 1.98, 0);
      pauldronL.rotation.z = 0.25;
      pauldronL.castShadow = true;
      const trimL = new THREE.Mesh(new THREE.BoxGeometry(0.66, 0.14, 0.72), goldMat);
      trimL.position.set(-0.82, 2.24, 0);
      trimL.rotation.z = 0.25;
      const pauldronR = pauldronL.clone();
      pauldronR.position.x = 0.82;
      pauldronR.rotation.z = -0.25;
      const trimR = trimL.clone();
      trimR.position.x = 0.82;
      trimR.rotation.z = -0.25;
      // 蓝色长披风
      const cape = new THREE.Mesh(new THREE.BoxGeometry(1.05, 1.35, 0.1), primaryMat);
      cape.position.set(0, 1.38, -0.46);
      cape.rotation.x = 0.2;
      capeMesh = cape;
      // 头与棕色短发
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.34, 14, 12), skinMat);
      head.position.y = 2.42;
      const hair = new THREE.Mesh(new THREE.SphereGeometry(0.38, 12, 10, 0, Math.PI * 2, 0, Math.PI * 0.55), mkMat({ color: '#5c3a21', roughness: 0.8 }));
      hair.position.y = 2.46;
      leftLeg = mkLimb(-0.26, 0.96, 0.17, 0.15, 0.96, primaryMat, goldMat);
      rightLeg = mkLimb(0.26, 0.96, 0.17, 0.15, 0.96, primaryMat, goldMat);
      leftArm = mkLimb(-0.78, 1.82, 0.16, 0.14, 0.84, primaryMat, goldMat);
      rightArm = mkLimb(0.78, 1.82, 0.16, 0.14, 0.84, primaryMat, goldMat);
      // 德玛西亚巨宽大宝剑
      const sword = new THREE.Group();
      sword.position.set(0.08, -0.72, 0.24);
      sword.rotation.x = Math.PI / 2.6;
      const guard = new THREE.Mesh(new THREE.BoxGeometry(0.86, 0.18, 0.18), goldMat);
      guard.position.y = 0.25;
      const blade = new THREE.Mesh(new THREE.BoxGeometry(0.42, 2.25, 0.08), metalMat);
      blade.position.y = 1.45;
      const edge = new THREE.Mesh(new THREE.BoxGeometry(0.14, 2.1, 0.11), goldMat);
      edge.position.y = 1.45;
      const tip = new THREE.Mesh(new THREE.ConeGeometry(0.3, 0.52, 4), metalMat);
      tip.rotation.y = Math.PI / 4;
      tip.position.y = 2.82;
      sword.add(guard, blade, edge, tip);
      rightArm.add(sword);
      bodyGroup.add(chest, chestGold, skirt, pauldronL, trimL, pauldronR, trimR, cape, head, hair, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 102 诺克战斧（诺手）：暗红重装 + 巨型尖刺恶魔肩甲 + 超大猩红双刃战斧 ====================
    case 102: {
      bodyGroup.scale.setScalar(1.16);
      const armorDark = mkMat({ color: '#2b191d', roughness: 0.45, metalness: 0.65 });
      const crimson = mkMat({ color: '#dc2626', emissive: '#991b1b', emissiveIntensity: 0.42, roughness: 0.32, metalness: 0.55 });
      const chest = new THREE.Mesh(new THREE.CylinderGeometry(0.68, 0.44, 1.12, 10), armorDark);
      chest.position.y = 1.62;
      chest.castShadow = true;
      const belt = new THREE.Mesh(new THREE.CylinderGeometry(0.48, 0.52, 0.24, 10), crimson);
      belt.position.y = 1.06;
      // 标志性不对称带尖刺重装肩甲（三根猩红铁刺直冲上方）
      const bigPauldron = new THREE.Mesh(new THREE.DodecahedronGeometry(0.48, 0), armorDark);
      bigPauldron.position.set(-0.82, 2.02, 0);
      bigPauldron.castShadow = true;
      for (const [sx, sy, rz] of [[-0.95, 2.52, 0.35], [-0.72, 2.6, 0.05], [-0.52, 2.48, -0.22]]) {
        const sp = new THREE.Mesh(new THREE.ConeGeometry(0.11, 0.58, 6), crimson);
        sp.position.set(sx, sy, 0);
        sp.rotation.z = rz;
        bodyGroup.add(sp);
      }
      const rightPauldron = new THREE.Mesh(new THREE.BoxGeometry(0.48, 0.42, 0.54), crimson);
      rightPauldron.position.set(0.76, 1.98, 0);
      // 暗红残破披风
      const cape = new THREE.Mesh(new THREE.ConeGeometry(0.72, 1.48, 4), crimson);
      cape.rotation.y = Math.PI / 4;
      cape.scale.set(1.15, 1, 0.16);
      cape.position.set(0, 1.32, -0.45);
      cape.rotation.x = 0.22;
      capeMesh = cape;
      // 硬朗短发头颅
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.34, 14, 12), skinMat);
      head.position.y = 2.44;
      const hair = new THREE.Mesh(new THREE.CylinderGeometry(0.36, 0.38, 0.26, 8), darkMat);
      hair.position.y = 2.68;
      leftLeg = mkLimb(-0.27, 0.96, 0.18, 0.16, 0.96, armorDark, crimson);
      rightLeg = mkLimb(0.27, 0.96, 0.18, 0.16, 0.96, armorDark, crimson);
      leftArm = mkLimb(-0.78, 1.84, 0.17, 0.15, 0.86, armorDark, crimson);
      rightArm = mkLimb(0.78, 1.84, 0.17, 0.15, 0.86, armorDark, crimson);
      // 超大猩红诺克萨斯断头战斧
      const axe = new THREE.Group();
      axe.position.set(0.1, -0.68, 0.22);
      axe.rotation.x = Math.PI / 2.5;
      const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.07, 0.07, 2.75, 8), darkMat);
      shaft.position.y = 1.1;
      const mainBlade = new THREE.Mesh(new THREE.BoxGeometry(0.95, 1.05, 0.1), crimson);
      mainBlade.position.set(0.45, 2.15, 0);
      const backSpike = new THREE.Mesh(new THREE.ConeGeometry(0.26, 0.72, 4), metalMat);
      backSpike.rotation.z = Math.PI / 2;
      backSpike.position.set(-0.36, 2.15, 0);
      axe.add(shaft, mainBlade, backSpike);
      rightArm.add(axe);
      bodyGroup.add(chest, belt, bigPauldron, rightPauldron, cape, head, hair, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 103 影刃刺客（劫）：修长暗影忍者 + 背部悬浮旋转血红手里剑 + 双臂猩红腕刀 ====================
    case 103: {
      bodyGroup.scale.setScalar(1.0);
      const ninjaMat = mkMat({ color: '#18181b', roughness: 0.45, metalness: 0.5 });
      const redGlow = mkMat({ color: '#f43f5e', emissive: '#e11d48', emissiveIntensity: 0.95, roughness: 0.2 });
      const torso = new THREE.Mesh(new THREE.CylinderGeometry(0.46, 0.3, 1.02, 10), ninjaMat);
      torso.position.set(0, 1.52, 0.08);
      torso.rotation.x = 0.18;
      torso.castShadow = true;
      const scarf = new THREE.Mesh(new THREE.TorusGeometry(0.36, 0.1, 8, 16), redGlow);
      scarf.rotation.x = Math.PI / 2;
      scarf.position.set(0, 2.04, 0.12);
      // 银灰忍者铁面头盔 + 发光血红双目
      const helm = new THREE.Mesh(new THREE.SphereGeometry(0.38, 14, 12), metalMat);
      helm.position.set(0, 2.34, 0.15);
      const visor = new THREE.Mesh(new THREE.BoxGeometry(0.48, 0.11, 0.22), redGlow);
      visor.position.set(0, 2.36, 0.42);
      // 背部悬浮旋转大号血红手里剑（从俯视瞬间识别劫！）
      orbitGroup = new THREE.Group();
      orbitGroup.position.set(0, 1.75, -0.58);
      const shuriHub = new THREE.Mesh(new THREE.CylinderGeometry(0.22, 0.22, 0.1, 8), darkMat);
      shuriHub.rotation.x = Math.PI / 2;
      orbitGroup.add(shuriHub);
      for (let k = 0; k < 4; k++) {
        const a = (k / 4) * Math.PI * 2;
        const fin = new THREE.Mesh(new THREE.ConeGeometry(0.18, 0.92, 4), redGlow);
        fin.position.set(Math.cos(a) * 0.55, Math.sin(a) * 0.55, 0);
        fin.rotation.z = a - Math.PI / 2;
        orbitGroup.add(fin);
      }
      leftLeg = mkLimb(-0.2, 0.96, 0.13, 0.11, 0.96, ninjaMat, metalMat);
      rightLeg = mkLimb(0.2, 0.96, 0.13, 0.11, 0.96, ninjaMat, metalMat);
      leftArm = mkLimb(-0.56, 1.82, 0.12, 0.1, 0.8, ninjaMat, metalMat);
      rightArm = mkLimb(0.56, 1.82, 0.12, 0.1, 0.8, ninjaMat, metalMat);
      // 双臂长款发光血红腕刃
      const mkWristBlade = () => {
        const b = new THREE.Mesh(new THREE.ConeGeometry(0.16, 1.55, 4), redGlow);
        b.rotation.x = Math.PI / 2;
        b.position.set(0, -0.68, 0.72);
        return b;
      };
      leftArm.add(mkWristBlade());
      rightArm.add(mkWristBlade());
      bodyGroup.add(torso, scarf, helm, visor, orbitGroup, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 104 盲僧武者（李青）：赤膊武僧 + 红布蒙眼长飘带 + 双拳燃烧金色气功环 ====================
    case 104: {
      bodyGroup.scale.setScalar(1.02);
      const monkRed = mkMat({ color: '#b91c1c', roughness: 0.65 });
      const chiGold = mkMat({ color: '#fde047', emissive: '#f59e0b', emissiveIntensity: 1.0, roughness: 0.2 });
      // 赤膊精壮上身 + 红色武僧斜挎腰带 + 宽松武道裤
      const torso = new THREE.Mesh(new THREE.CylinderGeometry(0.5, 0.35, 1.0, 12), skinMat);
      torso.position.y = 1.56;
      torso.castShadow = true;
      const sash = new THREE.Mesh(new THREE.TorusGeometry(0.42, 0.12, 8, 16), monkRed);
      sash.rotation.x = Math.PI / 2;
      sash.position.y = 1.06;
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.34, 14, 12), skinMat);
      head.position.y = 2.34;
      // 标志性猩红蒙眼布 + 后飘双长红飘带
      const blindfold = new THREE.Mesh(new THREE.CylinderGeometry(0.37, 0.37, 0.16, 14), monkRed);
      blindfold.position.y = 2.38;
      const ribbon = new THREE.Mesh(new THREE.BoxGeometry(0.24, 0.1, 1.25), monkRed);
      ribbon.position.set(0, 2.34, -0.72);
      ribbon.rotation.x = -0.25;
      capeMesh = ribbon;
      leftLeg = mkLimb(-0.22, 0.96, 0.2, 0.15, 0.96, mkMat({ color: '#422006', roughness: 0.8 }), whiteMat);
      rightLeg = mkLimb(0.22, 0.96, 0.2, 0.15, 0.96, mkMat({ color: '#422006', roughness: 0.8 }), whiteMat);
      leftArm = mkLimb(-0.58, 1.84, 0.14, 0.12, 0.8, skinMat, monkRed);
      rightArm = mkLimb(0.58, 1.84, 0.14, 0.12, 0.8, skinMat, monkRed);
      // 双拳环绕耀眼金黄气功波环
      const chiL = new THREE.Mesh(new THREE.TorusGeometry(0.28, 0.08, 8, 16), chiGold);
      chiL.position.set(0, -0.78, 0.16);
      const chiR = chiL.clone();
      leftArm.add(chiL);
      rightArm.add(chiR);
      bodyGroup.add(torso, sash, head, blindfold, ribbon, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 105 光辉魔导（拉克丝）：白金礼裙 + 背后发光光翼光轮 + 长柄星芒法杖 ====================
    case 105: {
      bodyGroup.scale.setScalar(1.0);
      const dressMat = mkMat({ color: '#f8fafc', roughness: 0.4, metalness: 0.15 });
      const lightGlow = mkMat({ color: '#7dd3fc', emissive: '#38bdf8', emissiveIntensity: 1.1, roughness: 0.15 });
      const bodice = new THREE.Mesh(new THREE.CylinderGeometry(0.38, 0.28, 0.85, 12), dressMat);
      bodice.position.y = 1.62;
      bodice.castShadow = true;
      const skirt = new THREE.Mesh(new THREE.ConeGeometry(0.68, 1.18, 14), dressMat);
      skirt.position.y = 0.72;
      skirt.castShadow = true;
      const goldBelt = new THREE.Mesh(new THREE.TorusGeometry(0.34, 0.07, 8, 20), goldMat);
      goldBelt.rotation.x = Math.PI / 2;
      goldBelt.position.y = 1.24;
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.33, 14, 12), skinMat);
      head.position.y = 2.32;
      const hair = new THREE.Mesh(new THREE.SphereGeometry(0.38, 14, 12, 0, Math.PI * 2, 0, Math.PI * 0.65), goldMat);
      hair.position.set(0, 2.36, -0.05);
      // 背后悬浮旋转的圣光水晶羽翼光环（超高辨识度！）
      orbitGroup = new THREE.Group();
      orbitGroup.position.set(0, 1.95, -0.52);
      const halo = new THREE.Mesh(new THREE.TorusGeometry(0.62, 0.06, 8, 24), lightGlow);
      orbitGroup.add(halo);
      for (const sx of [-0.72, 0.72]) {
        const wing = new THREE.Mesh(new THREE.OctahedronGeometry(0.32, 0), lightGlow);
        wing.scale.set(1.6, 0.55, 0.25);
        wing.position.set(sx, 0.15, 0);
        orbitGroup.add(wing);
      }
      leftLeg = mkLimb(-0.16, 0.82, 0.11, 0.09, 0.8, whiteMat);
      rightLeg = mkLimb(0.16, 0.82, 0.11, 0.09, 0.8, whiteMat);
      leftArm = mkLimb(-0.48, 1.84, 0.1, 0.09, 0.74, dressMat, goldMat);
      rightArm = mkLimb(0.48, 1.84, 0.1, 0.09, 0.74, dressMat, goldMat);
      // 超长闪耀星芒光杖
      const staff = new THREE.Group();
      staff.position.set(0.1, -0.35, 0.35);
      staff.rotation.x = 0.26;
      const pole = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.055, 2.75, 8), goldMat);
      pole.position.y = 0.55;
      const star = new THREE.Mesh(new THREE.OctahedronGeometry(0.38, 0), lightGlow);
      star.position.y = 2.02;
      staff.add(pole, star);
      rightArm.add(staff);
      bodyGroup.add(bodice, skirt, goldBelt, head, hair, orbitGroup, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 106 烈焰萝莉（安妮）：娇小蓬蓬红裙 + 双马尾发髻 + 3 颗绕身旋转烈焰火球 ====================
    case 106: {
      bodyGroup.scale.setScalar(0.86);
      const dressRed = mkMat({ color: '#e11d48', roughness: 0.45 });
      const fireMat = mkMat({ color: '#fb923c', emissive: '#ea580c', emissiveIntensity: 1.2, roughness: 0.15 });
      const dress = new THREE.Mesh(new THREE.ConeGeometry(0.68, 1.38, 12), dressRed);
      dress.position.y = 0.98;
      dress.castShadow = true;
      // 可爱大头 + 标志性猫耳双发髻
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.42, 14, 12), skinMat);
      head.position.y = 2.15;
      const hair = new THREE.Mesh(new THREE.SphereGeometry(0.46, 12, 10, 0, Math.PI * 2, 0, Math.PI * 0.58), darkMat);
      hair.position.y = 2.2;
      const earL = new THREE.Mesh(new THREE.ConeGeometry(0.18, 0.38, 6), dressRed);
      earL.position.set(-0.38, 2.66, 0);
      earL.rotation.z = 0.28;
      const earR = earL.clone();
      earR.position.x = 0.38;
      earR.rotation.z = -0.28;
      // 3 颗持续环绕旋转的炽热火球（俯视一眼认出安妮！）
      orbitGroup = new THREE.Group();
      orbitGroup.position.set(0, 1.55, 0);
      for (let k = 0; k < 3; k++) {
        const a = (k / 3) * Math.PI * 2;
        const orb = new THREE.Mesh(new THREE.SphereGeometry(0.28, 10, 10), fireMat);
        orb.position.set(Math.cos(a) * 1.18, 0, Math.sin(a) * 1.18);
        orbitGroup.add(orb);
      }
      leftLeg = mkLimb(-0.18, 0.72, 0.11, 0.1, 0.7, whiteMat, darkMat);
      rightLeg = mkLimb(0.18, 0.72, 0.11, 0.1, 0.7, whiteMat, darkMat);
      leftArm = mkLimb(-0.5, 1.62, 0.1, 0.09, 0.65, dressRed);
      rightArm = mkLimb(0.5, 1.62, 0.1, 0.09, 0.65, dressRed);
      bodyGroup.add(dress, head, hair, earL, earR, orbitGroup, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 107 寒冰游侠（艾希）：冰雪白披风兜帽 + 背负冰箭壶 + 巨型发光寒冰晶弓 ====================
    case 107: {
      bodyGroup.scale.setScalar(1.0);
      const iceBlue = mkMat({ color: '#0369a1', roughness: 0.42, metalness: 0.25 });
      const frostGlow = mkMat({ color: '#bae6fd', emissive: '#38bdf8', emissiveIntensity: 1.05, roughness: 0.12 });
      const tunic = new THREE.Mesh(new THREE.CylinderGeometry(0.42, 0.36, 1.04, 12), iceBlue);
      tunic.position.y = 1.52;
      tunic.castShadow = true;
      // 标志性宽大白毛边冰雪长斗篷 + 尖头兜帽
      const cape = new THREE.Mesh(new THREE.ConeGeometry(0.75, 1.5, 6), whiteMat);
      cape.scale.set(1.05, 1, 0.25);
      cape.position.set(0, 1.32, -0.42);
      cape.rotation.x = 0.22;
      capeMesh = cape;
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.32, 14, 12), skinMat);
      head.position.y = 2.3;
      const hood = new THREE.Mesh(new THREE.ConeGeometry(0.52, 0.72, 10), iceBlue);
      hood.position.set(0, 2.58, -0.08);
      hood.rotation.x = -0.22;
      const quiver = new THREE.Mesh(new THREE.CylinderGeometry(0.14, 0.12, 0.92, 8), frostGlow);
      quiver.position.set(0.28, 1.82, -0.45);
      quiver.rotation.z = -0.45;
      leftLeg = mkLimb(-0.18, 0.94, 0.12, 0.1, 0.94, darkMat, iceBlue);
      rightLeg = mkLimb(0.18, 0.94, 0.12, 0.1, 0.94, darkMat, iceBlue);
      leftArm = mkLimb(-0.5, 1.82, 0.11, 0.09, 0.76, iceBlue, whiteMat);
      rightArm = mkLimb(0.5, 1.82, 0.11, 0.09, 0.76, iceBlue, whiteMat);
      // 巨型透亮寒冰长弓 + 搭弦冰箭
      const bow = new THREE.Group();
      bow.position.set(0, -0.48, 0.62);
      const arc = new THREE.Mesh(new THREE.TorusGeometry(0.95, 0.08, 8, 22, Math.PI), frostGlow);
      arc.rotation.y = Math.PI / 2;
      const arrow = new THREE.Mesh(new THREE.CylinderGeometry(0.04, 0.04, 1.5, 6), frostGlow);
      arrow.rotation.x = Math.PI / 2;
      arrow.position.z = 0.35;
      bow.add(arc, arrow);
      leftArm.add(bow);
      bodyGroup.add(tunic, cape, head, hood, quiver, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 108 圣枪游侠（卢锡安）：高领白色风衣 + 前伸双持发光圣光手枪 ====================
    case 108: {
      bodyGroup.scale.setScalar(1.02);
      const coatMat = mkMat({ color: '#e2e8f0', roughness: 0.45, metalness: 0.2 });
      const gunGlow = mkMat({ color: '#38bdf8', emissive: '#0284c7', emissiveIntensity: 1.0, roughness: 0.15 });
      const chest = new THREE.Mesh(new THREE.CylinderGeometry(0.46, 0.36, 1.04, 10), coatMat);
      chest.position.y = 1.56;
      chest.castShadow = true;
      const collar = new THREE.Mesh(new THREE.CylinderGeometry(0.46, 0.42, 0.36, 10, 1, true), darkMat);
      collar.position.y = 2.18;
      // 双片风衣下摆
      const coatTail = new THREE.Mesh(new THREE.BoxGeometry(0.86, 1.18, 0.14), coatMat);
      coatTail.position.set(0, 1.05, -0.36);
      coatTail.rotation.x = 0.25;
      capeMesh = coatTail;
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.33, 14, 12), skinMat);
      head.position.y = 2.34;
      const dreads = new THREE.Mesh(new THREE.SphereGeometry(0.38, 10, 10, 0, Math.PI * 2, 0, Math.PI * 0.6), darkMat);
      dreads.position.set(0, 2.38, -0.05);
      leftLeg = mkLimb(-0.2, 0.96, 0.13, 0.11, 0.96, darkMat, coatMat);
      rightLeg = mkLimb(0.2, 0.96, 0.13, 0.11, 0.96, darkMat, coatMat);
      leftArm = mkLimb(-0.56, 1.84, 0.12, 0.1, 0.78, coatMat);
      rightArm = mkLimb(0.56, 1.84, 0.12, 0.1, 0.78, coatMat);
      // 标志性前指超大圣光双枪
      const mkRelicGun = () => {
        const g = new THREE.Group();
        const body = new THREE.Mesh(new THREE.BoxGeometry(0.16, 0.24, 1.05), whiteMat);
        body.position.set(0, -0.62, 0.65);
        const rail = new THREE.Mesh(new THREE.BoxGeometry(0.2, 0.12, 0.72), gunGlow);
        rail.position.set(0, -0.58, 0.76);
        g.add(body, rail);
        return g;
      };
      leftArm.add(mkRelicGun());
      rightArm.add(mkRelicGun());
      bodyGroup.add(chest, collar, coatTail, head, dreads, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 109 熔岩巨像（石头人）：完全非人巨岩山岳怪兽剪影 + 炽热岩浆裂芯 + 巨石双拳 ====================
    case 109: {
      bodyGroup.scale.setScalar(1.22);
      const basalt = mkMat({ color: '#44403c', roughness: 0.88, metalness: 0.12 });
      const lava = mkMat({ color: '#fb923c', emissive: '#ea580c', emissiveIntensity: 1.35, roughness: 0.2 });
      // 庞大佝偻山峰岩体躯干（明显比所有人形宽大浑厚！）
      const mainRock = new THREE.Mesh(new THREE.DodecahedronGeometry(0.95, 0), basalt);
      mainRock.scale.set(1.22, 1.15, 0.95);
      mainRock.position.set(0, 1.55, 0);
      mainRock.castShadow = true;
      // 背部直刺天空的熔岩山峰石脊
      const peak1 = new THREE.Mesh(new THREE.ConeGeometry(0.45, 1.25, 5), basalt);
      peak1.position.set(-0.38, 2.55, -0.25);
      peak1.rotation.z = 0.22;
      const peak2 = new THREE.Mesh(new THREE.ConeGeometry(0.52, 1.48, 5), basalt);
      peak2.position.set(0.22, 2.68, -0.18);
      peak2.rotation.z = -0.15;
      // 胸口与石缝炽热熔岩核心
      const magmaCore = new THREE.Mesh(new THREE.OctahedronGeometry(0.44, 0), lava);
      magmaCore.position.set(0, 1.62, 0.78);
      const rockHead = new THREE.Mesh(new THREE.DodecahedronGeometry(0.42, 0), basalt);
      rockHead.position.set(0, 2.02, 0.72);
      leftLeg = mkLimb(-0.42, 0.78, 0.28, 0.32, 0.78, basalt);
      rightLeg = mkLimb(0.42, 0.78, 0.28, 0.32, 0.78, basalt);
      leftArm = mkLimb(-1.12, 1.75, 0.32, 0.38, 1.1, basalt);
      rightArm = mkLimb(1.12, 1.75, 0.32, 0.38, 1.1, basalt);
      // 巨型熔岩岩石重拳
      const fistL = new THREE.Mesh(new THREE.DodecahedronGeometry(0.56, 0), basalt);
      fistL.position.set(0, -1.12, 0.22);
      const lavaFistL = new THREE.Mesh(new THREE.OctahedronGeometry(0.32, 0), lava);
      lavaFistL.position.set(0, -1.12, 0.56);
      leftArm.add(fistL, lavaFistL);
      rightArm.add(fistL.clone(), lavaFistL.clone());
      bodyGroup.add(mainRock, peak1, peak2, magmaCore, rockHead, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }

    // ==================== 110 星灵圣女（索拉卡）：紫金浮空圣女长裙 + 金色弯月独角 + 背后旋转双星环 + 弯月法杖 ====================
    default: {
      bodyGroup.scale.setScalar(1.0);
      const purpleDress = mkMat({ color: '#9333ea', roughness: 0.42, metalness: 0.2 });
      const starGold = mkMat({ color: '#fde047', emissive: '#eab308', emissiveIntensity: 1.0, roughness: 0.2 });
      const gown = new THREE.Mesh(new THREE.ConeGeometry(0.66, 1.68, 14), purpleDress);
      gown.position.y = 1.08;
      gown.castShadow = true;
      const head = new THREE.Mesh(new THREE.SphereGeometry(0.33, 14, 12), mkMat({ color: '#e9d5ff', roughness: 0.5 }));
      head.position.y = 2.34;
      const hair = new THREE.Mesh(new THREE.ConeGeometry(0.46, 0.95, 10), whiteMat);
      hair.position.set(0, 2.25, -0.34);
      hair.rotation.x = -0.35;
      // 标志性额头长弯月金角
      const horn = new THREE.Mesh(new THREE.ConeGeometry(0.1, 0.65, 8), starGold);
      horn.position.set(0, 2.82, 0.22);
      horn.rotation.x = 0.36;
      // 背后双层旋转星灵金环
      orbitGroup = new THREE.Group();
      orbitGroup.position.set(0, 1.85, -0.5);
      const ring1 = new THREE.Mesh(new THREE.TorusGeometry(0.75, 0.06, 8, 24), starGold);
      const ring2 = new THREE.Mesh(new THREE.TorusGeometry(0.48, 0.05, 8, 20), mkMat({ color: '#c084fc', emissive: '#a855f7', emissiveIntensity: 0.9 }));
      ring2.rotation.x = Math.PI / 3;
      orbitGroup.add(ring1, ring2);
      leftLeg = mkLimb(-0.15, 0.72, 0.1, 0.08, 0.7, purpleDress);
      rightLeg = mkLimb(0.15, 0.72, 0.1, 0.08, 0.7, purpleDress);
      leftArm = mkLimb(-0.48, 1.82, 0.1, 0.09, 0.72, purpleDress, starGold);
      rightArm = mkLimb(0.48, 1.82, 0.1, 0.09, 0.72, purpleDress, starGold);
      const staff = new THREE.Group();
      staff.position.set(0.12, -0.38, 0.36);
      staff.rotation.x = 0.24;
      const pole = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.05, 2.65, 8), starGold);
      pole.position.y = 0.5;
      const moon = new THREE.Mesh(new THREE.TorusGeometry(0.38, 0.09, 8, 18, Math.PI * 1.35), starGold);
      moon.position.y = 1.98;
      staff.add(pole, moon);
      rightArm.add(staff);
      bodyGroup.add(gown, head, hair, horn, orbitGroup, leftLeg, rightLeg, leftArm, rightArm);
      break;
    }
  }

  // 脚下清晰阵营光圈 + 前向箭头（己方主角金圈、友军天青、敌军绯红）
  const ringColor = isSelf ? '#fde047' : hero.team === 1 ? '#38bdf8' : '#f87171';
  const ringGeo = new THREE.RingGeometry(1.05, 1.26, 36);
  ringGeo.rotateX(-Math.PI / 2);
  const ringMat = new THREE.MeshBasicMaterial({
    color: ringColor,
    transparent: true,
    opacity: isSelf ? 0.94 : 0.72,
    side: THREE.DoubleSide,
    depthWrite: false,
    polygonOffset: true,
    polygonOffsetFactor: -2,
  });
  const selectionRing = new THREE.Mesh(ringGeo, ringMat);
  selectionRing.position.y = 0.12;
  root.add(selectionRing);

  // 仅主角脚下：以自己为圆心显示清晰普攻射程圈（近战 ~3m / 远程 ~9.6~10.2m）
  let attackRangeRing: THREE.Mesh | undefined;
  if (isSelf) {
    const atkRadius = Math.max(2.4, def.attackRange / 1000 + 0.65);
    const atkGeo = new THREE.RingGeometry(atkRadius - 0.14, atkRadius, 64);
    atkGeo.rotateX(-Math.PI / 2);
    const atkMat = new THREE.MeshBasicMaterial({
      color: '#7dd3fc',
      transparent: true,
      opacity: 0.42,
      side: THREE.DoubleSide,
      depthWrite: false,
      polygonOffset: true,
      polygonOffsetFactor: -1,
    });
    attackRangeRing = new THREE.Mesh(atkGeo, atkMat);
    attackRangeRing.position.y = 0.1;
    root.add(attackRangeRing);
  }

  const arrowGeo = new THREE.ConeGeometry(0.28, 0.56, 3);
  arrowGeo.rotateX(Math.PI / 2);
  const facingArrow = new THREE.Mesh(arrowGeo, ringMat);
  facingArrow.position.set(0, 0.14, 1.52);
  bodyGroup.add(facingArrow);

  // 持久化状态光效：护盾能量球 + 强化/加速/旋风充能环
  const shieldDome = new THREE.Mesh(
    new THREE.SphereGeometry(1.6, 16, 12),
    new THREE.MeshBasicMaterial({ color: '#38bdf8', transparent: true, opacity: 0.34, depthWrite: false }),
  );
  shieldDome.position.y = 1.48;
  shieldDome.visible = false;
  root.add(shieldDome);

  const empowerHalo = new THREE.Mesh(
    new THREE.TorusGeometry(1.22, 0.1, 8, 28),
    new THREE.MeshBasicMaterial({ color: def.accentColor, transparent: true, opacity: 0.88, depthWrite: false }),
  );
  empowerHalo.rotation.x = Math.PI / 2;
  empowerHalo.position.y = 1.38;
  empowerHalo.visible = false;
  root.add(empowerHalo);

  // 9. 按 B 回城专属 3D 传送法阵（底部 24 段环形进度圈 + 旋转六芒星 + 通天半透青蓝光柱 + 双层上升螺旋光环）
  const recallGroup = new THREE.Group();
  const recallBaseGeo = new THREE.RingGeometry(1.38, 1.88, 36);
  recallBaseGeo.rotateX(-Math.PI / 2);
  const recallBase = new THREE.Mesh(
    recallBaseGeo,
    new THREE.MeshBasicMaterial({ color: '#0c4a6e', transparent: true, opacity: 0.72, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -3 }),
  );
  recallBase.position.y = 0.15;

  // 脚底外圈 24 段 360° 顺时针填充进度条，直观看出还剩多久传送回泉水
  const segStep = (Math.PI * 2) / 24;
  for (let s = 0; s < 24; s++) {
    const segGeo = new THREE.RingGeometry(1.44, 1.84, 3, 1, s * segStep, segStep * 0.86);
    segGeo.rotateX(-Math.PI / 2);
    const segMat = new THREE.MeshBasicMaterial({
      color: s >= 18 ? '#fde047' : '#38bdf8',
      transparent: true,
      opacity: 0.96,
      side: THREE.DoubleSide,
      depthWrite: false,
      polygonOffset: true,
      polygonOffsetFactor: -4,
    });
    const segMesh = new THREE.Mesh(segGeo, segMat);
    segMesh.position.y = 0.18;
    segMesh.name = `recall_seg_${s}`;
    segMesh.visible = false;
    recallGroup.add(segMesh);
  }

  const recallHexGeo = new THREE.RingGeometry(0.95, 1.12, 6);
  recallHexGeo.rotateX(-Math.PI / 2);
  const recallHex = new THREE.Mesh(
    recallHexGeo,
    new THREE.MeshBasicMaterial({ color: '#bae6fd', transparent: true, opacity: 0.9, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -3 }),
  );
  recallHex.position.y = 0.2;
  recallHex.name = 'recall_hex';
  const recallBeam = new THREE.Mesh(
    new THREE.CylinderGeometry(1.32, 1.55, 7.5, 24, 1, true),
    new THREE.MeshBasicMaterial({ color: '#38bdf8', transparent: true, opacity: 0.34, side: THREE.DoubleSide, depthWrite: false }),
  );
  recallBeam.position.y = 3.75;
  const recallRing1 = new THREE.Mesh(
    new THREE.TorusGeometry(1.45, 0.08, 8, 28),
    new THREE.MeshBasicMaterial({ color: '#7dd3fc', transparent: true, opacity: 0.9, depthWrite: false }),
  );
  recallRing1.rotation.x = Math.PI / 2;
  recallRing1.name = 'recall_ring_1';
  const recallRing2 = new THREE.Mesh(
    new THREE.TorusGeometry(1.22, 0.07, 8, 24),
    new THREE.MeshBasicMaterial({ color: '#fde047', transparent: true, opacity: 0.85, depthWrite: false }),
  );
  recallRing2.rotation.x = Math.PI / 2;
  recallRing2.name = 'recall_ring_2';
  recallGroup.add(recallBase, recallHex, recallBeam, recallRing1, recallRing2);
  recallGroup.visible = false;
  root.add(recallGroup);

  // 10. 眩晕头顶旋转三金星
  const stunStars = new THREE.Group();
  stunStars.position.y = 3.25;
  const starMat = new THREE.MeshBasicMaterial({ color: '#fde047' });
  for (let s = 0; s < 3; s++) {
    const a = (s / 3) * Math.PI * 2;
    const star = new THREE.Mesh(new THREE.OctahedronGeometry(0.22, 0), starMat);
    star.position.set(Math.cos(a) * 0.72, 0, Math.sin(a) * 0.72);
    stunStars.add(star);
  }
  stunStars.visible = false;
  root.add(stunStars);

  // 11. 禁锢脚下金色法阵枷锁环
  const rootCage = new THREE.Mesh(
    new THREE.TorusGeometry(1.3, 0.14, 8, 12),
    new THREE.MeshBasicMaterial({ color: '#facc15', transparent: true, opacity: 0.9, depthWrite: false }),
  );
  rootCage.rotation.x = Math.PI / 2;
  rootCage.position.y = 0.55;
  rootCage.visible = false;
  root.add(rootCage);

  // 12. 蓝/红/男爵 Buff 持久化旋转符文光环
  const buffRing = new THREE.Mesh(
    new THREE.TorusGeometry(1.42, 0.075, 8, 28),
    new THREE.MeshBasicMaterial({ color: '#a855f7', transparent: true, opacity: 0.85, depthWrite: false }),
  );
  buffRing.rotation.x = Math.PI / 2;
  buffRing.position.y = 0.35;
  buffRing.visible = false;
  root.add(buffRing);

  // 13. 诺手流血被动 1~5 层猩红血滴环绕印记（叠满 5 层呈血怒脉冲红光！）
  const bleedGroup = new THREE.Group();
  bleedGroup.position.y = 2.05;
  const bleedDrops: THREE.Mesh[] = [];
  const dropGeo = new THREE.OctahedronGeometry(0.18, 0);
  dropGeo.scale(0.85, 1.45, 0.85);
  const dropMat = new THREE.MeshBasicMaterial({ color: '#dc2626' });
  for (let b = 0; b < 5; b++) {
    const a = (b / 5) * Math.PI * 2;
    const drop = new THREE.Mesh(dropGeo, dropMat);
    drop.position.set(Math.cos(a) * 1.15, 0, Math.sin(a) * 1.15);
    drop.visible = false;
    bleedGroup.add(drop);
    bleedDrops.push(drop);
  }
  bleedGroup.visible = false;
  root.add(bleedGroup);

  return {
    root,
    bodyGroup,
    capeMesh,
    orbitGroup,
    leftArm,
    rightArm,
    leftLeg,
    rightLeg,
    selectionRing,
    attackRangeRing,
    facingArrow,
    shieldDome,
    empowerHalo,
    recallGroup,
    stunStars,
    rootCage,
    buffRing,
    bleedGroup,
    bleedDrops,
    materials,
  };
}

export function animateHeroMeshRig(
  rig: HeroMeshRig,
  hero: HeroUnit,
  elapsedSec: number,
  isMoving: boolean,
  stealthTranslucent: boolean,
  simTimeMs = 0,
): void {
  const opacity = stealthTranslucent ? 0.45 : 1.0;
  for (let i = 0; i < rig.materials.length; i++) {
    rig.materials[i].opacity = opacity;
  }

  if (!hero.alive) {
    rig.root.visible = false;
    return;
  }
  rig.root.visible = true;

  // 专属背部旋转物（安妮 3 火球绕转、劫手里剑高速旋转、光辉/星灵光环脉冲）
  if (rig.orbitGroup) {
    if (hero.heroId === 106) {
      rig.orbitGroup.rotation.y = elapsedSec * 3.2;
    } else if (hero.heroId === 103) {
      rig.orbitGroup.rotation.z = elapsedSec * 4.5;
    } else {
      rig.orbitGroup.rotation.z = elapsedSec * 1.6;
    }
  }

  // 实时显示护盾球体与强化攻击/加速充能光环
  rig.shieldDome.visible = hero.shield > 0;
  if (rig.shieldDome.visible) {
    rig.shieldDome.scale.setScalar(1 + Math.sin(elapsedSec * 7) * 0.05);
  }
  const hasEmpower =
    hero.empoweredAttackUntilMs > simTimeMs ||
    hero.hasteUntilMs > simTimeMs ||
    hero.spinUntilMs > simTimeMs ||
    hero.focusBuffUntilMs > simTimeMs ||
    hero.noxianMightUntilMs > simTimeMs;
  rig.empowerHalo.visible = hasEmpower;
  if (hasEmpower) {
    const eMat = rig.empowerHalo.material as THREE.MeshBasicMaterial;
    eMat.color.set(hero.noxianMightUntilMs > simTimeMs ? '#ef4444' : '#fde047');
    rig.empowerHalo.rotation.z = elapsedSec * (hero.noxianMightUntilMs > simTimeMs ? 8 : 5);
    rig.empowerHalo.position.y = 1.2 + Math.sin(elapsedSec * 6) * 0.34;
  }

  // 诺手出血被动：在目标英雄身周环绕 1~5 颗猩红血滴（满 5 层加速脉冲闪烁）
  const activeBleed = hero.bleedUntilMs > simTimeMs ? hero.bleedStacks : 0;
  rig.bleedGroup.visible = activeBleed > 0;
  if (activeBleed > 0) {
    rig.bleedGroup.rotation.y = elapsedSec * (activeBleed >= 5 ? 5.2 : 2.8);
    const pulse = activeBleed >= 5 ? 1.28 + Math.sin(elapsedSec * 14) * 0.22 : 1.0;
    for (let b = 0; b < rig.bleedDrops.length; b++) {
      const drop = rig.bleedDrops[b];
      drop.visible = b < activeBleed;
      drop.scale.setScalar(pulse);
    }
  }

  // 回城 4 秒引导：脚底 24 段 360° 环形进度条顺时针填充 + 旋转六芒星 + 螺旋升腾光环
  rig.recallGroup.visible = hero.recalling;
  if (hero.recalling) {
    const progress = Math.max(0, Math.min(1, 1 - hero.recallRemainingMs / 4000));
    const litCount = Math.max(1, Math.ceil(progress * 24));
    for (let s = 0; s < 24; s++) {
      const seg = rig.recallGroup.getObjectByName(`recall_seg_${s}`);
      if (seg) {
        seg.visible = s < litCount;
      }
    }
    const hex = rig.recallGroup.getObjectByName('recall_hex');
    if (hex) {
      hex.rotation.y = elapsedSec * (2.6 + progress * 4.5);
    }
    const r1 = rig.recallGroup.getObjectByName('recall_ring_1');
    const r2 = rig.recallGroup.getObjectByName('recall_ring_2');
    if (r1) {
      r1.position.y = 0.4 + ((elapsedSec * 2.4) % 1) * 4.2;
    }
    if (r2) {
      r2.position.y = 0.4 + ((elapsedSec * 2.4 + 0.5) % 1) * 4.2;
    }
  }

  // 眩晕旋转三金星 & 禁锢脚踝枷锁
  rig.stunStars.visible = hero.stunUntilMs > simTimeMs;
  if (rig.stunStars.visible) {
    rig.stunStars.rotation.y = elapsedSec * 6.5;
  }
  rig.rootCage.visible = hero.rootUntilMs > simTimeMs;
  if (rig.rootCage.visible) {
    rig.rootCage.rotation.z = elapsedSec * 3;
  }

  // 男爵(紫) / 红 Buff(红) / 蓝 Buff(蓝) 持久腰部符文环
  const hasBaron = hero.baronUntilMs > simTimeMs;
  const hasRed = hero.redBuffUntilMs > simTimeMs;
  const hasBlue = hero.blueBuffUntilMs > simTimeMs;
  rig.buffRing.visible = hasBaron || hasRed || hasBlue;
  if (rig.buffRing.visible) {
    const mat = rig.buffRing.material as THREE.MeshBasicMaterial;
    mat.color.set(hasBaron ? '#c084fc' : hasRed ? '#ef4444' : '#38bdf8');
    rig.buffRing.rotation.z = -elapsedSec * 2.5;
    rig.buffRing.position.y = 0.38 + Math.sin(elapsedSec * 4) * 0.1;
  }

  if (hero.attackAnimMs > 0) {
    const t = hero.attackAnimMs / 280;
    rig.rightArm.rotation.x = -1.85 * Math.sin(t * Math.PI);
    rig.leftArm.rotation.x = 0.5 * Math.sin(t * Math.PI);
  } else if (hero.castAnimMs > 0) {
    const t = hero.castAnimMs / 300;
    rig.rightArm.rotation.x = -2.25 * Math.sin(t * Math.PI);
    rig.leftArm.rotation.x = -1.9 * Math.sin(t * Math.PI);
  } else if (isMoving) {
    const swing = Math.sin(elapsedSec * 12 + hero.seat) * 0.72;
    rig.leftLeg.rotation.x = swing;
    rig.rightLeg.rotation.x = -swing;
    rig.leftArm.rotation.x = -swing * 0.7;
    rig.rightArm.rotation.x = swing * 0.7;
    if (rig.capeMesh) {
      rig.capeMesh.rotation.x = 0.34 + Math.sin(elapsedSec * 12 + hero.seat) * 0.14;
    }
    rig.bodyGroup.position.y = (hero.heroId === 110 ? 0.25 : 0) + Math.abs(Math.sin(elapsedSec * 12 + hero.seat)) * 0.12;
  } else {
    rig.leftLeg.rotation.x = 0;
    rig.rightLeg.rotation.x = 0;
    rig.leftArm.rotation.x = Math.sin(elapsedSec * 2.6 + hero.seat) * 0.08;
    rig.rightArm.rotation.x = -Math.sin(elapsedSec * 2.6 + hero.seat) * 0.08;
    rig.bodyGroup.position.y = (hero.heroId === 110 ? 0.28 : 0) + Math.sin(elapsedSec * 2.6 + hero.seat) * 0.04;
  }
}

export interface MinionMeshRig {
  root: THREE.Group;
  bodyGroup: THREE.Group;
  kind: MinionUnit['kind'];
  leftLeg?: THREE.Group;
  rightLeg?: THREE.Group;
  leftArm?: THREE.Group;
  rightArm?: THREE.Group;
  wheels?: THREE.Group[];
  barrel?: THREE.Mesh;
  orb?: THREE.Mesh;
}

export function createMinionMesh(m: MinionUnit): MinionMeshRig {
  const root = new THREE.Group();
  root.userData = { entityId: m.entityId, entityKind: 'minion', team: m.team };
  const bodyGroup = new THREE.Group();
  root.add(bodyGroup);

  const isBlue = m.team === 1;
  const teamCol = isBlue ? '#2563eb' : '#dc2626';
  const darkTeamCol = isBlue ? '#1e3a8a' : '#7f1d1d';
  const trimCol = isBlue ? '#93c5fd' : '#fca5a5';
  const eyeCol = isBlue ? '#38bdf8' : '#fde047';

  const bodyMat = new THREE.MeshStandardMaterial({ color: teamCol, roughness: 0.45, metalness: 0.22 });
  const darkBodyMat = new THREE.MeshStandardMaterial({ color: darkTeamCol, roughness: 0.65, metalness: 0.2 });
  const trimMat = new THREE.MeshStandardMaterial({
    color: trimCol,
    emissive: trimCol,
    emissiveIntensity: 0.28,
    roughness: 0.35,
    metalness: 0.5,
  });
  const goldMat = new THREE.MeshStandardMaterial({ color: '#eab308', roughness: 0.3, metalness: 0.72 });
  const woodMat = new THREE.MeshStandardMaterial({ color: '#78350f', roughness: 0.85 });
  const ironMat = new THREE.MeshStandardMaterial({ color: '#475569', roughness: 0.38, metalness: 0.72 });
  const bootMat = new THREE.MeshStandardMaterial({ color: '#1e293b', roughness: 0.6, metalness: 0.4 });
  const faceMat = new THREE.MeshStandardMaterial({ color: '#0f172a', roughness: 0.85 });
  const eyeMat = new THREE.MeshBasicMaterial({ color: eyeCol });

  // 炮车兵：带可旋转辐条车轮 + 后坐力炮管 + 车尾操控小兵头盔
  if (m.kind === 'cannon') {
    const chassis = new THREE.Mesh(new THREE.BoxGeometry(1.08, 0.36, 1.48), woodMat);
    chassis.position.y = 0.5;
    chassis.castShadow = true;
    const ironPlate = new THREE.Mesh(new THREE.BoxGeometry(1.14, 0.14, 1.54), ironMat);
    ironPlate.position.y = 0.68;
    const shieldFront = new THREE.Mesh(new THREE.BoxGeometry(1.12, 0.52, 0.14), bodyMat);
    shieldFront.position.set(0, 0.86, 0.72);
    shieldFront.castShadow = true;

    const barrel = new THREE.Mesh(new THREE.CylinderGeometry(0.2, 0.3, 1.38, 10), ironMat);
    barrel.rotation.x = Math.PI / 2 - 0.16;
    barrel.position.set(0, 1.02, 0.32);
    barrel.castShadow = true;
    const muzzleRing = new THREE.Mesh(new THREE.TorusGeometry(0.22, 0.05, 6, 12), goldMat);
    muzzleRing.position.set(0, 0.66, 0);
    muzzleRing.rotation.x = Math.PI / 2;
    barrel.add(muzzleRing);

    const crest = new THREE.Mesh(new THREE.BoxGeometry(0.7, 0.28, 0.56), bodyMat);
    crest.position.set(0, 0.92, -0.38);
    // 车尾小炮手头盔，提升辨识度
    const gunnerHood = new THREE.Mesh(new THREE.ConeGeometry(0.26, 0.44, 8), bodyMat);
    gunnerHood.position.set(0, 1.24, -0.45);

    const wheels: THREE.Group[] = [];
    const tireGeo = new THREE.CylinderGeometry(0.36, 0.36, 0.16, 12);
    tireGeo.rotateZ(Math.PI / 2);
    const spokeGeo = new THREE.BoxGeometry(0.18, 0.58, 0.08);
    for (const [wx, wz] of [
      [-0.64, 0.46],
      [0.64, 0.46],
      [-0.64, -0.46],
      [0.64, -0.46],
    ]) {
      const wheelPivot = new THREE.Group();
      wheelPivot.position.set(wx, 0.36, wz);
      const tire = new THREE.Mesh(tireGeo, bootMat);
      tire.castShadow = true;
      const spoke1 = new THREE.Mesh(spokeGeo, goldMat);
      const spoke2 = new THREE.Mesh(spokeGeo, goldMat);
      spoke2.rotation.x = Math.PI / 2;
      wheelPivot.add(tire, spoke1, spoke2);
      bodyGroup.add(wheelPivot);
      wheels.push(wheelPivot);
    }

    bodyGroup.add(chassis, ironPlate, shieldFront, barrel, crest, gunnerHood);
    return { root, bodyGroup, kind: m.kind, wheels, barrel };
  }

  // 人形小兵（近战步兵 / 远程法师 / 超级重甲兵）：完整可摆动双腿、靴子、手臂、铠甲/法袍、兜帽发光双目
  const s = m.kind === 'super' ? 1.38 : m.kind === 'ranged' ? 0.9 : 0.98;

  // 辅助创建带关节枢轴的小兵四肢（枢轴位于胯部/肩部）
  const mkMinionLeg = (x: number): THREE.Group => {
    const legPivot = new THREE.Group();
    legPivot.position.set(x * s, 0.52 * s, 0);
    const thigh = new THREE.Mesh(new THREE.CylinderGeometry(0.12 * s, 0.1 * s, 0.38 * s, 8), darkBodyMat);
    thigh.position.y = -0.19 * s;
    thigh.castShadow = true;
    const boot = new THREE.Mesh(new THREE.BoxGeometry(0.2 * s, 0.16 * s, 0.3 * s), bootMat);
    boot.position.set(0, -0.42 * s, 0.06 * s);
    boot.castShadow = true;
    legPivot.add(thigh, boot);
    return legPivot;
  };

  const mkMinionArm = (x: number): THREE.Group => {
    const armPivot = new THREE.Group();
    armPivot.position.set(x * s, 1.08 * s, 0);
    const pauldron = new THREE.Mesh(new THREE.SphereGeometry(0.16 * s, 8, 8), m.kind === 'super' ? goldMat : trimMat);
    const upper = new THREE.Mesh(new THREE.CylinderGeometry(0.09 * s, 0.08 * s, 0.42 * s, 7), bodyMat);
    upper.position.y = -0.22 * s;
    const glove = new THREE.Mesh(new THREE.SphereGeometry(0.1 * s, 7, 7), bootMat);
    glove.position.y = -0.44 * s;
    armPivot.add(pauldron, upper, glove);
    return armPivot;
  };

  const leftLeg = mkMinionLeg(-0.18);
  const rightLeg = mkMinionLeg(0.18);
  const leftArm = mkMinionArm(-0.42);
  const rightArm = mkMinionArm(0.42);

  // 躯干铠甲/短袍（底部抬高至 0.46*s，让双腿迈步在俯视角清晰可见！）
  const torso = new THREE.Mesh(
    new THREE.CylinderGeometry(0.32 * s, 0.38 * s, 0.66 * s, 10),
    bodyMat,
  );
  torso.position.y = 0.84 * s;
  torso.castShadow = true;

  const belt = new THREE.Mesh(new THREE.CylinderGeometry(0.37 * s, 0.39 * s, 0.12 * s, 10), goldMat);
  belt.position.y = 0.56 * s;

  // 头部暗影面罩 + 两只亮眼 + 经典尖顶兜帽
  const head = new THREE.Mesh(new THREE.SphereGeometry(0.26 * s, 10, 10), faceMat);
  head.position.set(0, 1.32 * s, 0.04 * s);
  const eyeL = new THREE.Mesh(new THREE.SphereGeometry(0.055 * s, 6, 6), eyeMat);
  eyeL.position.set(-0.09 * s, 1.34 * s, 0.25 * s);
  const eyeR = eyeL.clone();
  eyeR.position.x = 0.09 * s;

  const hood = new THREE.Mesh(
    new THREE.ConeGeometry(m.kind === 'ranged' ? 0.44 * s : 0.38 * s, m.kind === 'ranged' ? 0.68 * s : 0.54 * s, 10),
    bodyMat,
  );
  hood.position.set(0, (m.kind === 'ranged' ? 1.68 : 1.62) * s, -0.04 * s);
  hood.rotation.x = -0.18;
  hood.castShadow = true;

  // 兜帽金边饰环
  const hoodRim = new THREE.Mesh(new THREE.TorusGeometry(0.3 * s, 0.045 * s, 6, 12), trimMat);
  hoodRim.rotation.x = Math.PI / 2 - 0.18;
  hoodRim.position.set(0, 1.4 * s, 0.02 * s);

  bodyGroup.add(leftLeg, rightLeg, leftArm, rightArm, torso, belt, head, eyeL, eyeR, hood, hoodRim);

  let orb: THREE.Mesh | undefined;
  if (m.kind === 'ranged') {
    // 远程法师：右手持发光水晶法杖
    const staff = new THREE.Mesh(new THREE.CylinderGeometry(0.04 * s, 0.04 * s, 1.38 * s, 6), woodMat);
    staff.position.set(0.05 * s, -0.02 * s, 0.22 * s);
    staff.rotation.x = 0.22;
    orb = new THREE.Mesh(
      new THREE.OctahedronGeometry(0.18 * s, 0),
      new THREE.MeshStandardMaterial({ color: eyeCol, emissive: eyeCol, emissiveIntensity: 1.1, roughness: 0.15 }),
    );
    orb.position.set(0.05 * s, 0.72 * s, 0.36 * s);
    rightArm.add(staff, orb);
  } else if (m.kind === 'super') {
    // 超级兵：金色冠角 + 巨盾 + 重型能量战锤
    const hornL = new THREE.Mesh(new THREE.ConeGeometry(0.09 * s, 0.42 * s, 6), goldMat);
    hornL.position.set(-0.28 * s, 1.62 * s, 0.05 * s);
    hornL.rotation.z = 0.55;
    const hornR = hornL.clone();
    hornR.position.x = 0.28 * s;
    hornR.rotation.z = -0.55;
    bodyGroup.add(hornL, hornR);

    const towerShield = new THREE.Mesh(new THREE.BoxGeometry(0.14 * s, 0.88 * s, 0.64 * s), goldMat);
    towerShield.position.set(-0.14 * s, -0.3 * s, 0.26 * s);
    leftArm.add(towerShield);

    const hammerHandle = new THREE.Mesh(new THREE.CylinderGeometry(0.05 * s, 0.05 * s, 1.15 * s, 6), ironMat);
    hammerHandle.position.set(0.04 * s, -0.35 * s, 0.32 * s);
    hammerHandle.rotation.x = 0.85;
    const hammerHead = new THREE.Mesh(new THREE.BoxGeometry(0.32 * s, 0.36 * s, 0.52 * s), trimMat);
    hammerHead.position.set(0.04 * s, -0.05 * s, 0.76 * s);
    rightArm.add(hammerHandle, hammerHead);
  } else {
    // 近战步兵：左手圆盾 + 右手短剑
    const shield = new THREE.Mesh(new THREE.CylinderGeometry(0.34 * s, 0.34 * s, 0.09 * s, 10), trimMat);
    shield.rotation.x = Math.PI / 2;
    shield.position.set(-0.12 * s, -0.32 * s, 0.26 * s);
    const shieldBoss = new THREE.Mesh(new THREE.SphereGeometry(0.1 * s, 6, 6), goldMat);
    shieldBoss.position.set(-0.12 * s, -0.32 * s, 0.32 * s);
    leftArm.add(shield, shieldBoss);

    const sword = new THREE.Mesh(new THREE.BoxGeometry(0.09 * s, 0.82 * s, 0.07 * s), ironMat);
    sword.position.set(0.05 * s, -0.32 * s, 0.32 * s);
    sword.rotation.x = 0.78;
    const guard = new THREE.Mesh(new THREE.BoxGeometry(0.24 * s, 0.07 * s, 0.09 * s), goldMat);
    guard.position.set(0.05 * s, -0.42 * s, 0.16 * s);
    rightArm.add(sword, guard);
  }

  return { root, bodyGroup, kind: m.kind, leftLeg, rightLeg, leftArm, rightArm, orb };
}

export function animateMinionMeshRig(
  rig: MinionMeshRig,
  m: MinionUnit,
  elapsedSec: number,
  isMoving: boolean,
): void {
  const phase = elapsedSec * 15 + (m.entityId % 17) * 0.7;
  // 小兵攻击冷却 1100ms，前 320ms 为出招挥砍/发射动作
  const isAttacking = m.attackCooldownMs > 780;
  const atkT = isAttacking ? (1100 - m.attackCooldownMs) / 320 : 0;

  if (rig.kind === 'cannon') {
    if (rig.wheels && isMoving) {
      for (let i = 0; i < rig.wheels.length; i++) {
        rig.wheels[i].rotation.x += 0.22;
      }
      rig.bodyGroup.position.y = Math.abs(Math.sin(phase * 0.6)) * 0.05;
    } else {
      rig.bodyGroup.position.y = 0;
    }
    if (rig.barrel) {
      // 发射炮弹时炮管后坐力回缩弹回
      rig.barrel.position.z = isAttacking ? 0.32 - Math.sin(atkT * Math.PI) * 0.28 : 0.32;
    }
    return;
  }

  if (rig.orb) {
    rig.orb.rotation.y = elapsedSec * 3.5;
  }

  if (isMoving) {
    const legSwing = Math.sin(phase) * 0.85;
    if (rig.leftLeg) rig.leftLeg.rotation.x = legSwing;
    if (rig.rightLeg) rig.rightLeg.rotation.x = -legSwing;
    if (!isAttacking) {
      if (rig.leftArm) rig.leftArm.rotation.x = -legSwing * 0.55;
      if (rig.rightArm) rig.rightArm.rotation.x = legSwing * 0.55;
    }
    rig.bodyGroup.position.y = Math.abs(Math.sin(phase)) * 0.13;
    rig.bodyGroup.rotation.z = Math.sin(phase) * 0.08;
  } else {
    if (rig.leftLeg) rig.leftLeg.rotation.x = 0;
    if (rig.rightLeg) rig.rightLeg.rotation.x = 0;
    rig.bodyGroup.position.y = Math.sin(elapsedSec * 3 + m.entityId) * 0.03;
    rig.bodyGroup.rotation.z = 0;
    if (!isAttacking) {
      if (rig.leftArm) rig.leftArm.rotation.x = 0;
      if (rig.rightArm) rig.rightArm.rotation.x = 0;
    }
  }

  if (isAttacking) {
    const swing = Math.sin(atkT * Math.PI);
    if (rig.rightArm) rig.rightArm.rotation.x = -1.65 * swing;
    if (rig.leftArm) rig.leftArm.rotation.x = 0.45 * swing;
  }
}

export function createJungleMesh(j: JungleUnit): THREE.Group {
  const g = new THREE.Group();
  g.userData = { entityId: j.entityId, entityKind: 'jungle', team: 0 };

  if (j.kind === 'dragon') {
    const scaleMat = new THREE.MeshStandardMaterial({ color: '#ea580c', emissive: '#9a3412', emissiveIntensity: 0.45, roughness: 0.4, metalness: 0.25 });
    const glowMat = new THREE.MeshStandardMaterial({ color: '#fde047', emissive: '#f97316', emissiveIntensity: 1.1 });
    const torso = new THREE.Mesh(new THREE.CylinderGeometry(0.75, 1.15, 2.8, 10), scaleMat);
    torso.rotation.x = Math.PI / 2.2;
    torso.position.y = 2.4;
    torso.castShadow = true;
    const head = new THREE.Mesh(new THREE.ConeGeometry(0.72, 1.55, 8), scaleMat);
    head.rotation.x = Math.PI / 2.3;
    head.position.set(0, 3.25, 1.85);
    const wingL = new THREE.Mesh(new THREE.BoxGeometry(3.8, 0.14, 1.55), scaleMat);
    wingL.position.set(-2.0, 2.85, 0.1);
    wingL.rotation.z = 0.28;
    wingL.castShadow = true;
    const wingR = wingL.clone();
    wingR.position.x = 2.0;
    wingR.rotation.z = -0.28;
    const heart = new THREE.Mesh(new THREE.OctahedronGeometry(0.55, 0), glowMat);
    heart.position.set(0, 2.3, 0.9);
    g.add(torso, head, wingL, wingR, heart);
    return g;
  }

  if (j.kind === 'baron') {
    const voidMat = new THREE.MeshStandardMaterial({ color: '#6b21a8', emissive: '#4c1d95', emissiveIntensity: 0.55, roughness: 0.35, metalness: 0.35 });
    const eyeMat = new THREE.MeshBasicMaterial({ color: '#e879f9' });
    const base = new THREE.Mesh(new THREE.CylinderGeometry(1.1, 1.65, 3.6, 12), voidMat);
    base.position.y = 1.8;
    base.castShadow = true;
    const neck = new THREE.Mesh(new THREE.CylinderGeometry(0.85, 1.15, 2.6, 12), voidMat);
    neck.position.set(0, 4.3, 0.45);
    neck.rotation.x = 0.25;
    neck.castShadow = true;
    const crown = new THREE.Mesh(new THREE.DodecahedronGeometry(1.25, 0), voidMat);
    crown.position.set(0, 5.65, 0.95);
    for (const ex of [-0.45, 0, 0.45]) {
      const eye = new THREE.Mesh(new THREE.SphereGeometry(0.22, 8, 8), eyeMat);
      eye.position.set(ex, 5.7, 2.05);
      g.add(eye);
    }
    g.add(base, neck, crown);
    return g;
  }

  const isBlue = j.kind === 'blue_buff';
  const isRed = j.kind === 'red_buff';
  const mainColor = isBlue ? '#3b82f6' : isRed ? '#ef4444' : j.kind === 'wolves' ? '#64748b' : '#eab308';
  const glowColor = isBlue ? '#93c5fd' : isRed ? '#fca5a5' : '#fde047';
  const sc = isBlue || isRed ? 1.48 : 1.02;

  const rockMat = new THREE.MeshStandardMaterial({ color: '#475569', roughness: 0.78 });
  const coreMat = new THREE.MeshStandardMaterial({ color: mainColor, emissive: glowColor, emissiveIntensity: 0.75, roughness: 0.3 });

  const body = new THREE.Mesh(new THREE.DodecahedronGeometry(0.95 * sc, 0), rockMat);
  body.position.y = 1.18 * sc;
  body.castShadow = true;
  const core = new THREE.Mesh(new THREE.OctahedronGeometry(0.56 * sc, 0), coreMat);
  core.position.set(0, 1.35 * sc, 0.55 * sc);
  const head = new THREE.Mesh(new THREE.DodecahedronGeometry(0.52 * sc, 0), rockMat);
  head.position.y = 2.15 * sc;
  g.add(body, core, head);
  return g;
}

export function createSummonMesh(team: number): THREE.Group {
  const g = new THREE.Group();
  const mat = new THREE.MeshStandardMaterial({
    color: '#ea580c',
    emissive: '#f97316',
    emissiveIntensity: 0.85,
    roughness: 0.45,
  });
  const body = new THREE.Mesh(new THREE.DodecahedronGeometry(1.15, 1), mat);
  body.position.y = 1.3;
  body.castShadow = true;
  const head = new THREE.Mesh(new THREE.SphereGeometry(0.65, 12, 12), mat);
  head.position.y = 2.38;
  const ringGeo = new THREE.RingGeometry(1.3, 1.5, 24);
  ringGeo.rotateX(-Math.PI / 2);
  const ring = new THREE.Mesh(
    ringGeo,
    new THREE.MeshBasicMaterial({ color: team === 1 ? '#38bdf8' : '#f87171', side: THREE.DoubleSide }),
  );
  ring.position.y = 0.1;
  g.add(body, head, ring);
  return g;
}
