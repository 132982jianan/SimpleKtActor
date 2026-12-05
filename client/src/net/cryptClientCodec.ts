import forge from 'node-forge'

/**
 * 与服务端 SLM CryptServerCodec 字节级对齐的客户端混合加密与 varint32 防黏包/拆包编解码器：
 * 1. 生成 1024-bit RSA 密钥对，导出 X.509 SPKI DER 公钥并附加 varint32 包头发送至 Game；
 * 2. 收到服务端首包后用 RSA/ECB/PKCS1Padding（RSAES-PKCS1-V1_5）解密得到 16 字节 AES-128 密钥；
 * 3. 握手完成后所有上下行业务包均使用 AES-128-ECB-PKCS5Padding 加解密并附加 varint32 长度前缀。
 */
export class CryptClientCodec {
  private rsaKeyPair: forge.pki.rsa.KeyPair | null = null
  private aesKeyBinary: string | null = null
  private recvBuffer: Uint8Array = new Uint8Array(0)

  public isHandshakeDone(): boolean {
    return this.aesKeyBinary !== null
  }

  /**
   * 生成 RSA 密钥对并构建带 varint32 长度前缀的 X.509 公钥握手包。
   */
  public createHandshakeFrame(): Uint8Array {
    this.rsaKeyPair = forge.pki.rsa.generateKeyPair({ bits: 1024, e: 0x10001 })
    const asn1Pub = forge.pki.publicKeyToAsn1(this.rsaKeyPair.publicKey)
    const derBinary = forge.asn1.toDer(asn1Pub).getBytes()
    const pubBytes = binaryStringToBytes(derBinary)
    return prependVarint32(pubBytes)
  }

  /**
   * 加密明文 ClientMsg 字节并附加 varint32 长度前缀。
   */
  public encodeFrame(plainBytes: Uint8Array): Uint8Array {
    if (!this.aesKeyBinary) {
      throw new Error('AES 密钥尚未完成握手，无法发送加密帧')
    }
    const cipher = forge.cipher.createCipher('AES-ECB', this.aesKeyBinary)
    cipher.start()
    cipher.update(forge.util.createBuffer(bytesToBinaryString(plainBytes), 'raw'))
    cipher.finish()
    const encryptedBytes = binaryStringToBytes(cipher.output.getBytes())
    return prependVarint32(encryptedBytes)
  }

  /**
   * 喂入新收到的 WebSocket 二进制数据，按 varint32 拆包后执行握手解密或 AES 业务解密。
   * 返回：{ handshakeJustFinished, payloads }
   */
  public feedChunk(chunk: Uint8Array): { handshakeJustFinished: boolean; payloads: Uint8Array[] } {
    this.recvBuffer = concatBytes(this.recvBuffer, chunk)
    const payloads: Uint8Array[] = []
    let handshakeJustFinished = false

    while (true) {
      const frame = tryReadVarint32Frame(this.recvBuffer)
      if (!frame) {
        break
      }
      this.recvBuffer = frame.remaining

      if (!this.aesKeyBinary) {
        if (!this.rsaKeyPair) {
          throw new Error('缺少 RSA 密钥对，无法完成握手')
        }
        const encryptedKeyBin = bytesToBinaryString(frame.body)
        const rawAesKeyBin = this.rsaKeyPair.privateKey.decrypt(encryptedKeyBin, 'RSAES-PKCS1-V1_5')
        if (rawAesKeyBin.length !== 16) {
          throw new Error(`非法 AES 密钥长度: ${rawAesKeyBin.length}`)
        }
        this.aesKeyBinary = rawAesKeyBin
        handshakeJustFinished = true
        continue
      }

      const decipher = forge.cipher.createDecipher('AES-ECB', this.aesKeyBinary)
      decipher.start()
      decipher.update(forge.util.createBuffer(bytesToBinaryString(frame.body), 'raw'))
      const ok = decipher.finish()
      if (!ok) {
        throw new Error('AES 解密失败')
      }
      payloads.push(binaryStringToBytes(decipher.output.getBytes()))
    }

    return { handshakeJustFinished, payloads }
  }
}

function prependVarint32(body: Uint8Array): Uint8Array {
  const header: number[] = []
  let value = body.length >>> 0
  while (true) {
    if ((value & ~0x7f) === 0) {
      header.push(value)
      break
    }
    header.push((value & 0x7f) | 0x80)
    value >>>= 7
  }
  const out = new Uint8Array(header.length + body.length)
  out.set(header, 0)
  out.set(body, header.length)
  return out
}

function tryReadVarint32Frame(buf: Uint8Array): { body: Uint8Array; remaining: Uint8Array } | null {
  let length = 0
  let shift = 0
  let headerBytes = 0
  for (let i = 0; i < Math.min(buf.length, 5); i++) {
    const b = buf[i]
    length |= (b & 0x7f) << shift
    headerBytes++
    if ((b & 0x80) === 0) {
      if (buf.length < headerBytes + length) {
        return null
      }
      const body = buf.subarray(headerBytes, headerBytes + length)
      const remaining = buf.subarray(headerBytes + length)
      return { body, remaining }
    }
    shift += 7
  }
  return null
}

function concatBytes(a: Uint8Array, b: Uint8Array): Uint8Array {
  if (a.length === 0) {
    return b
  }
  if (b.length === 0) {
    return a
  }
  const merged = new Uint8Array(a.length + b.length)
  merged.set(a, 0)
  merged.set(b, a.length)
  return merged
}

function binaryStringToBytes(bin: string): Uint8Array {
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) {
    bytes[i] = bin.charCodeAt(i) & 0xff
  }
  return bytes
}

function bytesToBinaryString(bytes: Uint8Array): string {
  let str = ''
  for (let i = 0; i < bytes.length; i++) {
    str += String.fromCharCode(bytes[i])
  }
  return str
}
