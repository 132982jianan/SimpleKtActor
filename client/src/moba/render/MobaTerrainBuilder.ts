// 200x200 高清峡谷地形网格 + 石板凹凸法线 + 柔和暮蓝战争迷雾 Shader + 泉水旋转法阵与河道石阶桥

import * as THREE from 'three';
import { BLUE_FOUNTAIN, RED_FOUNTAIN, sampleTerrainHeightMeters } from '../sim/MobaMapData';
import { VISION_GRID_SIZE } from '../sim/MobaVisionSystem';
import { MobaTexturePack } from './MobaTextureFactory';

export interface MobaTerrainHandle {
  group: THREE.Group;
  groundMesh: THREE.Mesh;
  updateFog: (visionGrid: Uint8Array | null, elapsedSec: number) => void;
  dispose: () => void;
}

export function buildMobaTerrain(textures: MobaTexturePack): MobaTerrainHandle {
  const group = new THREE.Group();
  const disposables: Array<{ dispose: () => void }> = [];

  const geo = new THREE.PlaneGeometry(160, 160, 200, 200);
  geo.rotateX(-Math.PI / 2);
  geo.translate(80, 0, 80);

  const posAttr = geo.attributes.position as THREE.BufferAttribute;
  const colors = new Float32Array(posAttr.count * 3);
  for (let i = 0; i < posAttr.count; i++) {
    const x = posAttr.getX(i);
    const z = posAttr.getZ(i);
    const y = sampleTerrainHeightMeters(x, z);
    posAttr.setY(i, y);

    // 岩壁陡坡叠加冷峻青岩质感，草地与石路保持明快色彩
    if (y > 2.6) {
      const rockBlend = Math.min(1, (y - 2.6) / 2.2);
      colors[i * 3] = 1 - rockBlend * 0.22;
      colors[i * 3 + 1] = 1 - rockBlend * 0.24;
      colors[i * 3 + 2] = 1 - rockBlend * 0.18;
    } else {
      colors[i * 3] = 1;
      colors[i * 3 + 1] = 1;
      colors[i * 3 + 2] = 1;
    }
  }
  geo.setAttribute('color', new THREE.BufferAttribute(colors, 3));
  geo.computeVertexNormals();
  disposables.push(geo);

  const mat = new THREE.MeshStandardMaterial({
    map: textures.terrainAlbedo,
    bumpMap: textures.terrainBump,
    bumpScale: 0.22,
    roughnessMap: textures.terrainRoughness,
    roughness: 0.84,
    metalness: 0.05,
    vertexColors: true,
  });
  disposables.push(mat);

  // 柔和星夜靛蓝战争迷雾 Shader（迷雾区呈深邃蓝调而非浑浊黑灰）
  mat.onBeforeCompile = (shader) => {
    shader.uniforms.uFogTex = { value: textures.fogTexture };
    shader.vertexShader = shader.vertexShader
      .replace('#include <common>', '#include <common>\nvarying vec2 vWorldUv;')
      .replace(
        '#include <begin_vertex>',
        '#include <begin_vertex>\nvWorldUv = vec2(position.x / 160.0, position.z / 160.0);',
      );
    shader.fragmentShader = shader.fragmentShader
      .replace('#include <common>', '#include <common>\nuniform sampler2D uFogTex;\nvarying vec2 vWorldUv;')
      .replace(
        '#include <dithering_fragment>',
        `
        float vis = texture2D(uFogTex, clamp(vWorldUv, 0.0, 1.0)).r;
        vec3 fogTint = mix(vec3(0.42, 0.48, 0.58), vec3(1.0, 1.0, 1.0), smoothstep(0.05, 0.95, vis));
        gl_FragColor.rgb *= fogTint;
        #include <dithering_fragment>
        `,
      );
  };

  const groundMesh = new THREE.Mesh(geo, mat);
  groundMesh.receiveShadow = true;
  groundMesh.name = 'moba_terrain';
  group.add(groundMesh);

  // 蓝红泉水多层发光奥术法阵环
  const fountainRings: THREE.Mesh[] = [];
  for (const cfg of [
    { x: BLUE_FOUNTAIN.x / 1000, z: BLUE_FOUNTAIN.z / 1000, color: 0x38bdf8, accent: 0xfde047 },
    { x: RED_FOUNTAIN.x / 1000, z: RED_FOUNTAIN.z / 1000, color: 0xf87171, accent: 0xfde047 },
  ]) {
    const baseY = sampleTerrainHeightMeters(cfg.x, cfg.z) + 0.12;
    const outerGeo = new THREE.RingGeometry(4.4, 5.2, 48);
    outerGeo.rotateX(-Math.PI / 2);
    const outerMat = new THREE.MeshBasicMaterial({
      color: cfg.color,
      transparent: true,
      opacity: 0.72,
      side: THREE.DoubleSide,
      polygonOffset: true,
      polygonOffsetFactor: -1,
    });
    const outer = new THREE.Mesh(outerGeo, outerMat);
    outer.position.set(cfg.x, baseY, cfg.z);
    group.add(outer);

    const innerGeo = new THREE.RingGeometry(2.6, 3.0, 6);
    innerGeo.rotateX(-Math.PI / 2);
    const innerMat = new THREE.MeshBasicMaterial({
      color: cfg.accent,
      transparent: true,
      opacity: 0.6,
      side: THREE.DoubleSide,
      polygonOffset: true,
      polygonOffsetFactor: -1,
    });
    const inner = new THREE.Mesh(innerGeo, innerMat);
    inner.position.set(cfg.x, baseY + 0.03, cfg.z);
    group.add(inner);

    fountainRings.push(outer, inner);
    disposables.push(outerGeo, outerMat, innerGeo, innerMat);
  }

  // 中路河道装饰踏步石板桥（让中路跨河道更有层次感）
  const bridgeMat = new THREE.MeshStandardMaterial({ color: '#b8b09d', roughness: 0.78, metalness: 0.08 });
  const slabGeo = new THREE.BoxGeometry(5.6, 0.32, 1.8);
  disposables.push(bridgeMat, slabGeo);
  for (let i = -3; i <= 3; i++) {
    const sx = 80 + i * 1.95;
    const sz = 80 - i * 1.95;
    const slab = new THREE.Mesh(slabGeo, bridgeMat);
    slab.position.set(sx, sampleTerrainHeightMeters(sx, sz) + 0.08, sz);
    slab.rotation.y = Math.PI / 4;
    slab.receiveShadow = true;
    slab.castShadow = true;
    group.add(slab);
  }

  const smoothVis = new Float32Array(VISION_GRID_SIZE * VISION_GRID_SIZE).fill(1);
  const updateFog = (visionGrid: Uint8Array | null, elapsedSec: number) => {
    const fogData = textures.fogData;
    const total = VISION_GRID_SIZE * VISION_GRID_SIZE;
    for (let i = 0; i < total; i++) {
      const target = visionGrid ? visionGrid[i] : 1;
      smoothVis[i] += (target - smoothVis[i]) * 0.24;
      const byteVal = Math.max(0, Math.min(255, Math.round(smoothVis[i] * 255)));
      fogData[i * 4] = byteVal;
      fogData[i * 4 + 1] = byteVal;
      fogData[i * 4 + 2] = byteVal;
      fogData[i * 4 + 3] = 255;
    }
    textures.fogTexture.needsUpdate = true;

    for (let i = 0; i < fountainRings.length; i++) {
      fountainRings[i].rotation.y = (i % 2 === 0 ? 1 : -1.4) * elapsedSec * 0.45;
    }
  };

  return {
    group,
    groundMesh,
    updateFog,
    dispose: () => {
      for (const d of disposables) {
        d.dispose();
      }
    },
  };
}
