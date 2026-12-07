// 明快阳光奇幻三点光照（主日光 + 天地半球光 + 青银轮廓补光）+ 随相机跟踪的 2048 锐利阴影 + 碧波闪烁河道水体 Shader

import * as THREE from 'three';
import { BLUE_NEXUS_POS, RED_NEXUS_POS } from '../sim/MobaMapData';

export interface MobaEnvironmentHandle {
  update: (elapsedSec: number, focusX: number, focusZ: number) => void;
  dispose: () => void;
}

export function buildMobaEnvironment(scene: THREE.Scene): MobaEnvironmentHandle {
  scene.background = new THREE.Color('#223c52');
  scene.fog = new THREE.FogExp2('#264458', 0.0021);

  // 1. 明快天地半球漫反射（消除暗部死黑）
  const hemiLight = new THREE.HemisphereLight('#d6eeff', '#3f6338', 1.38);
  scene.add(hemiLight);

  // 2. 温暖午后斜射主日光（随相机中心移动的紧凑 48m 视锥，阴影清晰度提升 4 倍！）
  const sunLight = new THREE.DirectionalLight('#fff5de', 2.05);
  sunLight.position.set(112, 96, 118);
  sunLight.target.position.set(80, 0, 80);
  sunLight.castShadow = true;
  sunLight.shadow.mapSize.set(2048, 2048);
  sunLight.shadow.camera.near = 15;
  sunLight.shadow.camera.far = 210;
  const shadowSpan = 48;
  sunLight.shadow.camera.left = -shadowSpan;
  sunLight.shadow.camera.right = shadowSpan;
  sunLight.shadow.camera.top = shadowSpan;
  sunLight.shadow.camera.bottom = -shadowSpan;
  sunLight.shadow.bias = -0.0005;
  sunLight.shadow.normalBias = 0.04;
  scene.add(sunLight);
  scene.add(sunLight.target);

  // 3. 反向天青轮廓补光（为英雄与防御塔暗面勾勒精致立体高光）
  const rimLight = new THREE.DirectionalLight('#7dd3fc', 0.58);
  rimLight.position.set(25, 42, 20);
  scene.add(rimLight);

  // 4. 蓝红水晶圣殿点光源
  const blueCrystalLight = new THREE.PointLight('#38bdf8', 3.5, 42);
  blueCrystalLight.position.set(BLUE_NEXUS_POS.x / 1000, 7.0, BLUE_NEXUS_POS.z / 1000);
  scene.add(blueCrystalLight);

  const redCrystalLight = new THREE.PointLight('#f87171', 3.5, 42);
  redCrystalLight.position.set(RED_NEXUS_POS.x / 1000, 7.0, RED_NEXUS_POS.z / 1000);
  scene.add(redCrystalLight);

  // 5. 碧波闪烁动态河道水体 Shader（焦散光纹 + 阳光高光 + 柔软水沫岸线）
  const waterGeo = new THREE.PlaneGeometry(152, 152, 1, 1);
  waterGeo.rotateX(-Math.PI / 2);
  const waterMat = new THREE.ShaderMaterial({
    transparent: true,
    depthWrite: false,
    uniforms: {
      uTime: { value: 0 },
      uShallowColor: { value: new THREE.Color('#38a3a5') },
      uDeepColor: { value: new THREE.Color('#135570') },
      uSkyColor: { value: new THREE.Color('#d8f3ff') },
    },
    vertexShader: `
      varying vec3 vWorldPos;
      void main() {
        vec4 wp = modelMatrix * vec4(position, 1.0);
        vWorldPos = wp.xyz;
        gl_Position = projectionMatrix * viewMatrix * wp;
      }
    `,
    fragmentShader: `
      uniform float uTime;
      uniform vec3 uShallowColor;
      uniform vec3 uDeepColor;
      uniform vec3 uSkyColor;
      varying vec3 vWorldPos;

      void main() {
        vec2 p = vWorldPos.xz;
        float riverDist = abs(p.x - p.y) * 0.7071;
        float along = (p.x + p.y) * 0.5;
        if (along < 15.0 || along > 145.0 || riverDist > 12.2) {
          discard;
        }
        float flow = along * 0.28 - uTime * 1.65;
        float warp1 = sin(p.x * 0.35 + p.y * 0.22 - uTime * 0.9) * 1.6;
        float warp2 = cos(p.y * 0.42 - p.x * 0.28 + uTime * 0.75) * 1.4;
        float w1 = sin((p.x - p.y) * 0.55 + warp1 + flow) * 0.5 + 0.5;
        float w2 = sin((p.x + p.y) * 0.48 + warp2 - uTime * 1.35) * 0.5 + 0.5;
        float band = smoothstep(0.62, 0.96, w1 * 0.6 + w2 * 0.4);

        vec3 baseCol = mix(uDeepColor, uShallowColor, smoothstep(0.0, 9.5, riverDist));
        vec3 col = mix(baseCol, uSkyColor, band * 0.34);
        float shore = smoothstep(11.6, 5.6, riverDist);
        float foam = smoothstep(6.2, 9.6, riverDist) * smoothstep(0.55, 0.9, w1) * 0.36;
        col += vec3(foam);
        gl_FragColor = vec4(col, shore * 0.80);
      }
    `,
  });
  const waterMesh = new THREE.Mesh(waterGeo, waterMat);
  waterMesh.position.set(80, -0.62, 80);
  scene.add(waterMesh);

  return {
    update: (elapsedSec: number, focusX: number, focusZ: number) => {
      waterMat.uniforms.uTime.value = elapsedSec;
      // 太阳阴影贴图随相机焦点平移并做 texel 对齐，杜绝阴影抖动
      const snapX = Math.round(focusX * 2) / 2;
      const snapZ = Math.round(focusZ * 2) / 2;
      sunLight.target.position.set(snapX, 0, snapZ);
      sunLight.position.set(snapX + 34, 88, snapZ + 40);
    },
    dispose: () => {
      waterGeo.dispose();
      waterMat.dispose();
    },
  };
}
