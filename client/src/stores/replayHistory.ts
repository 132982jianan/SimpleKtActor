import { ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import type { GameSocket } from '../net/gameSocket'
import { errorCodeText } from '../net/errorText'

export function createReplayHistory(socket: GameSocket) {
  const games = ref<ProtoView<proto.IReplaySummary>[]>([])
  const selectedGame = ref<ProtoView<proto.IReplaySummary> | null>(null)
  const playResponse = ref<ProtoView<proto.IReplayPlayResp> | null>(null)
  const loading = ref(false), error = ref('')
  let visible = false

  function close() {
    visible = false
    games.value = []
    selectedGame.value = null
    playResponse.value = null
    loading.value = false
    error.value = ''
  }
  function list() {
    visible = true
    selectedGame.value = null
    playResponse.value = null
    error.value = ''
    loading.value = true
    socket.send(proto.MsgId.MsgReplayListReq)
  }
  function openGame(game: ProtoView<proto.IReplaySummary>) {
    selectedGame.value = game
    playResponse.value = null
    loading.value = true
    error.value = ''
    socket.send(proto.MsgId.MsgReplayPlayReq, proto.ReplayPlayReq.encode(proto.ReplayPlayReq.fromObject({
      replayId: game.replayId,
    })).finish())
  }
  function receiveList(bytes: Uint8Array, now: number) {
    if (!visible || selectedGame.value) return
    const response = decodeView(proto.ReplayListResp, bytes)
    loading.value = false
    if (response.code !== proto.ErrorCode.ErrOk) {
      error.value = errorCodeText(response.code)
      return
    }
    games.value = response.games.filter(game => Number(game.expiresAt) > now)
  }
  function receivePlay(bytes: Uint8Array) {
    const response = decodeView(proto.ReplayPlayResp, bytes)
    if (!visible || !selectedGame.value || response.replayId !== selectedGame.value.replayId) return
    loading.value = false
    if (response.code !== proto.ErrorCode.ErrOk) {
      if (response.code === proto.ErrorCode.ReplayUnavailable) {
        games.value = games.value.filter(game => game.replayId !== response.replayId)
      }
      selectedGame.value = null
      error.value = errorCodeText(response.code)
      return
    }
    playResponse.value = response
  }
  function expire(now: number) {
    if (!visible) return
    if (games.value.some(game => Number(game.expiresAt) <= now)) {
      games.value = games.value.filter(game => Number(game.expiresAt) > now)
    }
    if (selectedGame.value && Number(selectedGame.value.expiresAt) <= now) {
      selectedGame.value = null
      playResponse.value = null
      loading.value = false
      error.value = '棋谱已满 72 小时，无法继续回放。'
    }
  }
  function clockChanged(now: number) {
    if (!visible) return
    expire(now)
    if (!selectedGame.value) list()
  }
  return { games, selectedGame, playResponse, loading, error, close, list, openGame, receiveList, receivePlay, expire, clockChanged }
}
