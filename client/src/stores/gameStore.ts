import { decodeView, type ProtoView } from '../net/protoView'
import { createReplayHistory } from './replayHistory'
import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { proto } from '../proto/game_proto'
import { globalConfig } from '../config/globalConfig'
import { fetchGameWsUrl } from '../net/portalApi'
import { GameSocket } from '../net/gameSocket'
import { errorCodeText } from '../net/errorText'

export type AppStage = 'login' | 'sector' | 'lobby' | 'room'

function toNum(v: number | { toNumber(): number } | null | undefined): number {
  if (v === null || v === undefined) {
    return 0
  }
  return typeof v === 'number' ? v : v.toNumber()
}

export const useGameStore = defineStore('game', () => {
  const socket = new GameSocket()
  const replayHistory = createReplayHistory(socket)

  // ==================== 基础会话与时钟状态 ====================
  const stage = ref<AppStage>('login')
  const taskPages = ref<ProtoView<proto.ITaskPage>[]>([])
  const claimingTask = ref(false)
  const hasTaskReward = computed(() => taskPages.value.some(page =>
    page.items?.some(item => !item.claimed && Number(item.progress) >= Number(item.target)) ||
    page.tiers?.some(tier => !tier.claimed && Number(page.activity) >= Number(tier.threshold))))
  const activityTabs = ref<ProtoView<proto.IActivityTabView>[]>([])
  const claimingActivity = ref(false)
  const hasActivityReward = computed(() => activityTabs.value.some(tab =>
    tab.activities?.some(act => {
      if (act.timeGift && !act.timeGift.claimed) {
        return true
      }
      const sign = act.sign
      if (!sign) {
        return false
      }
      const signedCount = Number(sign.signedCount ?? 0)
      return !!sign.days?.some(day => day.unlocked && !day.claimed) ||
        !!sign.milestones?.some(ms => !ms.claimed && signedCount >= Number(ms.needDays ?? 0))
    })))
  const shopShelf = ref<ProtoView<proto.IShopShelf> | null>(null)
  const shopBuying = ref(false)
  const hasFreeShopItem = computed(() => !!shopShelf.value?.items?.some(item =>
    item.priceFen === 0 && (item.purchased ?? 0) < (item.dailyLimit ?? 0)))
  const connecting = ref(false)
  const portalUrl = ref('')
  const lastLoginName = ref('player1')
  const accountId = ref('')
  const sectors = ref<ProtoView<proto.ISectorInfo>[]>([])
  const player = ref<ProtoView<proto.IPlayerBrief> | null>(null)
  const serverTimeMillis = ref<number>(Date.now())
  const toastMessage = ref('')
  const toastIsError = ref(false)
  const kickedModalMessage = ref('')

  // ==================== 匹配与跨玩法房间状态 ====================
  const matching = ref(false)
  const matchQueueSize = ref(0)
  const activeGameType = ref<number>(proto.GameType.GameUnknown)

  const messageListeners = new Set<(msgId: number, body: Uint8Array) => void>()
  const resetListeners = new Set<() => void>()
  const clockListeners = new Set<(now: number) => void>()

  function registerMessageListener(fn: (msgId: number, body: Uint8Array) => void) {
    messageListeners.add(fn)
  }

  function registerResetListener(fn: () => void) {
    resetListeners.add(fn)
  }

  function registerClockListener(fn: (now: number) => void) {
    clockListeners.add(fn)
  }

  function sendProto(msgId: proto.MsgId, body?: Uint8Array) {
    socket.send(msgId, body)
  }

  // ==================== 五子棋房间状态 ====================
  const roomId = ref('')
  const roomPlayers = ref<ProtoView<proto.IGomokuRoomPlayerInfo>[]>([])
  const board = ref<number[]>(new Array(globalConfig.boardSize * globalConfig.boardSize).fill(0))
  const currentTurn = ref<number>(proto.GomokuPieceColor.GomokuPieceBlack)
  const lastMove = ref<ProtoView<proto.IGomokuMoveRecord> | null>(null)
  const totalSteps = ref(0)
  const roomFinished = ref(false)
  const pendingDrawOfferBy = ref('')
  const incomingDrawOffer = ref<{ fromPlayerId: string; fromNickname: string } | null>(null)
  const gameOverData = ref<ProtoView<proto.IGomokuGameOverPush> | null>(null)
  const roomChats = ref<ProtoView<proto.IChatMessage>[]>([])

  // ==================== 聊天状态 ====================
  const worldChats = ref<ProtoView<proto.IChatMessage>[]>([])
  const guildChats = ref<ProtoView<proto.IChatMessage>[]>([])
  const privateChats = ref<Record<string, ProtoView<proto.IChatMessage>[]>>({})

  const privatePeers = ref<Record<string, { id: string; nickname: string; lastAt: number; preview: string }>>({})
  const selectedPeer = ref('')
  const chatChannel = ref<proto.ChatChannel>(proto.ChatChannel.ChatWorld)

  // 只记录当前连接收到的聊天推送。历史快照和自己发送的消息不产生未读。
  const unreadWorld = ref(false)
  const unreadGuild = ref(false)
  const unreadPeers = ref(new Set<string>())
  const hasPrivateUnread = computed(() => unreadPeers.value.size > 0)
  const hasChatUnread = computed(() => unreadWorld.value || unreadGuild.value || hasPrivateUnread.value)
  let visibleChannel = proto.ChatChannel.ChatUnknown
  let visiblePeer = ''

  function setVisibleChat(channel = proto.ChatChannel.ChatUnknown, peer = '') {
    visibleChannel = channel
    visiblePeer = peer
    if (channel === proto.ChatChannel.ChatWorld) {
      unreadWorld.value = false
    } else if (channel === proto.ChatChannel.ChatGuild) {
      unreadGuild.value = false
    } else if (channel === proto.ChatChannel.ChatPrivate && peer) {
      unreadPeers.value.delete(peer)
    }
  }

  function noteIncomingChat(msg: ProtoView<proto.IChatMessage>) {
    if (!msg.senderId || msg.senderId === myPlayerId.value) {
      return
    }
    if (!document.hidden && msg.channel === visibleChannel &&
        (msg.channel !== proto.ChatChannel.ChatPrivate || msg.senderId === visiblePeer)) {
      return
    }
    if (msg.channel === proto.ChatChannel.ChatWorld) {
      unreadWorld.value = true
    } else if (msg.channel === proto.ChatChannel.ChatGuild) {
      unreadGuild.value = true
    } else if (msg.channel === proto.ChatChannel.ChatPrivate) {
      unreadPeers.value.add(msg.senderId)
    }
  }

  function rememberPeer(id: string, name = '', message?: ProtoView<proto.IChatMessage>) {
    if (!id || id === myPlayerId.value) return
    const old = privatePeers.value[id]
    const time = toNum(message?.timestamp)
    privatePeers.value[id] = {
      id, nickname: name || old?.nickname || '',
      lastAt: Math.max(old?.lastAt || 0, time),
      preview: message && time >= (old?.lastAt || 0) ? message.content || '' : old?.preview || '',
    }
  }

  function openPrivateChat(id: string, name: string) {
    rememberPeer(id, name)
    selectedPeer.value = id
    chatChannel.value = proto.ChatChannel.ChatPrivate
  }

  function rememberMessagePeer(msg: ProtoView<proto.IChatMessage>) {
    const incoming = msg.senderId !== myPlayerId.value
    rememberPeer((incoming ? msg.senderId : msg.targetId) || '', incoming ? msg.senderName || '' : '', msg)
  }

  // ==================== 好友状态 ====================
  const friends = ref<ProtoView<proto.IFriendItem>[]>([])
  const friendApplies = ref<ProtoView<proto.IFriendApplyItem>[]>([])
  const friendRecommends = ref<ProtoView<proto.IPlayerBrief>[]>([])
  const friendSearchResults = ref<ProtoView<proto.IPlayerBrief>[]>([])
  const sentTodayCount = ref(0)
  const sentDailyLimit = ref(globalConfig.friendDailySendLimit)
  const claimedTodayCount = ref(0)
  const claimedDailyLimit = ref(globalConfig.friendDailyClaimLimit)
  const pendingApplyCount = ref(0)

  // ==================== 公会状态 ====================
  const myGuild = ref<ProtoView<proto.IGuildDetail> | null>(null)
  const guildList = ref<ProtoView<proto.IGuildBrief>[]>([])

  // ==================== 排行榜状态（积分榜 / 豆子榜） ====================
  const rankType = ref<number>(proto.RankType.RankScore)
  const rankEntries = ref<ProtoView<proto.IRankEntry>[]>([])
  const myRank = ref(0)
  const myRankScore = ref('0')

  // ==================== 拍卖行状态 ====================
  const auctionSortType = ref<number>(proto.AuctionSortType.AuctionSortNewest)
  const auctionItems = ref<ProtoView<proto.IAuctionItem>[]>([])
  const auctionMyItems = ref<ProtoView<proto.IAuctionItem>[]>([])
  const auctionRecords = ref<ProtoView<proto.IAuctionRecord>[]>([])
  const auctionLoading = ref(false)
  const auctionSubmitting = ref(false)
  const auctionLoaded = ref(false)

  const myPlayerId = computed(() => player.value?.playerId || '')
  const canClaimFriendGift = computed(() => claimedTodayCount.value < claimedDailyLimit.value &&
    friends.value.some(friend => friend.hasClaimableGift))
  const hasUnreadFriendChat = computed(() => friends.value.some(f => unreadPeers.value.has(f.brief?.playerId || '')))
  const guildRole = computed(() => myGuild.value?.members?.find(m => m.brief?.playerId === myPlayerId.value)?.role ??
    proto.GuildRole.GuildRoleNone)
  const pendingGuildApplies = computed(() => guildRole.value >= proto.GuildRole.GuildRoleViceLeader ?
    myGuild.value?.applies?.length || 0 : 0)
  watch(() => myGuild.value?.guildId, (_current, previous) => {
    if (previous) {
      guildChats.value = []
      unreadGuild.value = false
    }
  }, { flush: 'sync' })

  const myRoomPlayer = computed(() => roomPlayers.value.find((p) => p.brief?.playerId === myPlayerId.value) || null)
  const opponentRoomPlayer = computed(() => roomPlayers.value.find((p) => p.brief?.playerId !== myPlayerId.value) || null)
  const isMyTurn = computed(() => {
    if (roomFinished.value || !myRoomPlayer.value) {
      return false
    }
    return myRoomPlayer.value.color === currentTurn.value
  })

  let clockTimer: number | null = null
  let clockAnchorMillis = 0
  let clockAnchorTick = 0
  function syncServerClock(serverTime: Parameters<typeof toNum>[0]) {
    const millis = toNum(serverTime)
    if (millis <= 0) {
      return
    }
    clockAnchorMillis = millis
    clockAnchorTick = performance.now()
    serverTimeMillis.value = millis
    if (clockTimer !== null) {
      return
    }
    clockTimer = window.setInterval(() => {
      serverTimeMillis.value = clockAnchorMillis + (performance.now() - clockAnchorTick)
      replayHistory.expire(serverTimeMillis.value)
      for (const listener of clockListeners) listener(serverTimeMillis.value)
    }, 1000)
  }

  function showToast(msg: string, isError = false) {
    toastMessage.value = msg
    toastIsError.value = isError
    window.setTimeout(() => {
      if (toastMessage.value === msg) {
        toastMessage.value = ''
      }
    }, 3500)
  }

  socket.onMessage((msgId, body) => {
    handleIncoming(msgId, body)
    for (const listener of messageListeners) {
      listener(msgId, body)
    }
  })

  socket.onClose((reason) => {
    if (stage.value !== 'login' && !kickedModalMessage.value) {
      showToast(`连接已断开：${reason}，请重新登录`, true)
      resetToLogin(false)
    }
  })

  function resetToLogin(clearKicked = true) {
    replayHistory.close()
    socket.disconnect()
    if (clockTimer !== null) {
      window.clearInterval(clockTimer)
      clockTimer = null
    }
    stage.value = 'login'
    matching.value = false
    activeGameType.value = proto.GameType.GameUnknown
    for (const listener of resetListeners) listener()
    accountId.value = ''
    player.value = null
    taskPages.value = []
    claimingTask.value = false
    activityTabs.value = []
    claimingActivity.value = false
    shopShelf.value = null
    shopBuying.value = false
    auctionItems.value = []
    auctionMyItems.value = []
    auctionRecords.value = []
    auctionLoading.value = false
    auctionSubmitting.value = false
    auctionLoaded.value = false
    auctionSortType.value = proto.AuctionSortType.AuctionSortNewest
    setVisibleChat()
    unreadWorld.value = false
    unreadGuild.value = false
    unreadPeers.value.clear()
    pendingApplyCount.value = 0
    friendApplies.value = []
    claimedTodayCount.value = 0
    sentTodayCount.value = 0
    privatePeers.value = {}
    privateChats.value = {}
    selectedPeer.value = ''
    chatChannel.value = proto.ChatChannel.ChatWorld
    worldChats.value = []
    guildChats.value = []
    roomChats.value = []
    friends.value = []
    myGuild.value = null
    sectors.value = []
    roomId.value = ''
    gameOverData.value = null
    incomingDrawOffer.value = null
    if (clearKicked) {
      kickedModalMessage.value = ''
    }
  }

  async function loginAccount(loginName: string) {
    const trimmed = loginName.trim()
    if (!trimmed) {
      showToast('请输入账号名称', true)
      return
    }
    lastLoginName.value = trimmed
    kickedModalMessage.value = ''
    connecting.value = true
    try {
      const wsUrl = await fetchGameWsUrl(portalUrl.value)
      await socket.connect(wsUrl)

      const reqBody = proto.AccountLoginReq.encode(
        proto.AccountLoginReq.fromObject({
          loginType: proto.LoginType.LoginDebug,
          loginName: trimmed,
          token: '',
        }),
      ).finish()
      socket.send(proto.MsgId.MsgAccountLoginReq, reqBody)
    } catch (err) {
      showToast(err instanceof Error ? err.message : String(err), true)
    } finally {
      connecting.value = false
    }
  }

  function requestSectorList() {
    socket.send(proto.MsgId.MsgSectorListReq)
  }

  function enterSector(sectorId: number) {
    const body = proto.PlayerLoginReq.encode(proto.PlayerLoginReq.fromObject({ sectorId })).finish()
    socket.send(proto.MsgId.MsgPlayerLoginReq, body)
  }

  function requestTaskList() {
    socket.send(proto.MsgId.MsgTaskListReq)
  }

  function requestActivityList() {
    socket.send(proto.MsgId.MsgActivityListReq)
  }

  function claimActivitySign(activityId: number, kind: proto.ActivitySignKind, targetId: number) {
    if (claimingActivity.value) {
      return
    }
    try {
      socket.send(proto.MsgId.MsgActivitySignReq, proto.ActivitySignReq.encode({
        activityId, kind, targetId,
      }).finish())
      claimingActivity.value = true
    } catch {
      showToast('连接已断开，请重新登录', true)
    }
  }

  function claimActivityTimeGift(activityId: number) {
    if (claimingActivity.value) {
      return
    }
    try {
      socket.send(proto.MsgId.MsgActivityTimeGiftClaimReq, proto.ActivityTimeGiftClaimReq.encode({
        activityId,
      }).finish())
      claimingActivity.value = true
    } catch {
      showToast('连接已断开，请重新登录', true)
    }
  }

  function claimTask(page: ProtoView<proto.ITaskPage>, kind: proto.TaskClaimKind, rewardId = 0) {
    if (claimingTask.value) {
      return
    }
    try {
      socket.send(proto.MsgId.MsgTaskClaimReq, proto.TaskClaimReq.encode({
        period: page.period, periodStart: page.periodStart, kind, rewardId,
      }).finish())
      claimingTask.value = true
    } catch {
      showToast('连接已断开，请重新登录', true)
    }
  }

  function requestShopList() {
    socket.send(proto.MsgId.MsgShopListReq)
  }

  function buyShopItem(item: ProtoView<proto.IShopItem>, day: string) {
    if (shopBuying.value || !day) {
      return
    }
    try {
      socket.send(proto.MsgId.MsgShopBuyReq, proto.ShopBuyReq.encode({
        shopId: item.shopId, day, purchased: item.purchased, priceFen: item.priceFen, beans: item.beans,
      }).finish())
      shopBuying.value = true
    } catch {
      showToast('连接已断开，请重新登录', true)
    }
  }

  function startMatch() {
    socket.send(proto.MsgId.MsgGomokuMatchStartReq)
  }

  function cancelMatch() {
    socket.send(proto.MsgId.MsgGomokuMatchCancelReq)
  }

  function makeMove(x: number, y: number) {
    const body = proto.GomokuMoveReq.encode(proto.GomokuMoveReq.fromObject({ x, y })).finish()
    socket.send(proto.MsgId.MsgGomokuMoveReq, body)
  }

  function resignGame() {
    socket.send(proto.MsgId.MsgGomokuResignReq)
  }

  function offerDraw() {
    socket.send(proto.MsgId.MsgGomokuDrawOfferReq)
  }

  function respondDraw(accept: boolean) {
    const body = proto.GomokuDrawRespondReq.encode(proto.GomokuDrawRespondReq.fromObject({ accept })).finish()
    socket.send(proto.MsgId.MsgGomokuDrawRespondReq, body)
    incomingDrawOffer.value = null
  }

  function leaveFinishedRoom() {
    roomId.value = ''
    roomFinished.value = false
    gameOverData.value = null
    incomingDrawOffer.value = null
    activeGameType.value = proto.GameType.GameUnknown
    stage.value = 'lobby'
    requestRankList(rankType.value)
  }

  // ==================== 聊天操作 ====================
  function sendChat(channel: number, content: string, targetId = '') {
    const trimmed = content.trim()
    if (!trimmed) {
      return
    }
    const body = proto.ChatSendReq.encode(
      proto.ChatSendReq.fromObject({ channel, targetId: targetId || '0', content: trimmed }),
    ).finish()
    socket.send(proto.MsgId.MsgChatSendReq, body)
  }

  function requestChatHistory(channel: number, targetId = '') {
    const body = proto.ChatHistoryReq.encode(
      proto.ChatHistoryReq.fromObject({ channel, targetId: targetId || '0' }),
    ).finish()
    socket.send(proto.MsgId.MsgChatHistoryReq, body)
  }

  // ==================== 好友操作 ====================
  function requestFriendList() {
    socket.send(proto.MsgId.MsgFriendListReq)
  }

  function requestFriendApplies() {
    socket.send(proto.MsgId.MsgFriendApplyListReq)
  }

  function requestFriendRecommends() {
    socket.send(proto.MsgId.MsgFriendRecommendReq)
  }

  function searchFriend(keyword: string) {
    const body = proto.FriendSearchReq.encode(proto.FriendSearchReq.fromObject({ keyword })).finish()
    socket.send(proto.MsgId.MsgFriendSearchReq, body)
  }

  function applyFriend(targetPlayerId: string) {
    const body = proto.FriendApplyReq.encode(proto.FriendApplyReq.fromObject({ targetPlayerId })).finish()
    socket.send(proto.MsgId.MsgFriendApplyReq, body)
  }

  function handleFriendApply(fromPlayerId: string, accept: boolean) {
    const body = proto.FriendHandleApplyReq.encode(
      proto.FriendHandleApplyReq.fromObject({ fromPlayerId, accept }),
    ).finish()
    socket.send(proto.MsgId.MsgFriendHandleApplyReq, body)
  }

  function deleteFriend(targetPlayerId: string) {
    const body = proto.FriendDeleteReq.encode(proto.FriendDeleteReq.fromObject({ targetPlayerId })).finish()
    socket.send(proto.MsgId.MsgFriendDeleteReq, body)
  }

  function sendFriendGift(targetPlayerId: string) {
    const body = proto.FriendSendGiftReq.encode(proto.FriendSendGiftReq.fromObject({ targetPlayerId })).finish()
    socket.send(proto.MsgId.MsgFriendSendGiftReq, body)
  }

  function claimFriendGift(fromPlayerId: string) {
    const body = proto.FriendClaimGiftReq.encode(proto.FriendClaimGiftReq.fromObject({ fromPlayerId })).finish()
    socket.send(proto.MsgId.MsgFriendClaimGiftReq, body)
  }

  function oneKeyFriendGift() {
    socket.send(proto.MsgId.MsgFriendOneKeyGiftReq)
  }

  // ==================== 公会操作 ====================
  function requestMyGuild() {
    socket.send(proto.MsgId.MsgGuildInfoReq)
  }

  function requestGuildList(keyword = '') {
    const body = proto.GuildListReq.encode(proto.GuildListReq.fromObject({ keyword })).finish()
    socket.send(proto.MsgId.MsgGuildListReq, body)
  }

  function createGuild(name: string, notice: string, autoJoin: boolean) {
    const body = proto.GuildCreateReq.encode(
      proto.GuildCreateReq.fromObject({ name, notice, autoJoin }),
    ).finish()
    socket.send(proto.MsgId.MsgGuildCreateReq, body)
  }

  function applyGuild(guildId: string) {
    const body = proto.GuildApplyReq.encode(proto.GuildApplyReq.fromObject({ guildId })).finish()
    socket.send(proto.MsgId.MsgGuildApplyReq, body)
  }

  function handleGuildApply(applicantId: string, accept: boolean) {
    const body = proto.GuildHandleApplyReq.encode(
      proto.GuildHandleApplyReq.fromObject({ applicantId, accept }),
    ).finish()
    socket.send(proto.MsgId.MsgGuildHandleApplyReq, body)
  }

  function kickGuildMember(targetPlayerId: string) {
    const body = proto.GuildKickReq.encode(proto.GuildKickReq.fromObject({ targetPlayerId })).finish()
    socket.send(proto.MsgId.MsgGuildKickReq, body)
  }

  function leaveGuild() {
    socket.send(proto.MsgId.MsgGuildLeaveReq)
  }

  function updateGuildNotice(notice: string) {
    const body = proto.GuildUpdateNoticeReq.encode(proto.GuildUpdateNoticeReq.fromObject({ notice })).finish()
    socket.send(proto.MsgId.MsgGuildUpdateNoticeReq, body)
  }

  function updateGuildSetting(autoJoin: boolean) {
    const body = proto.GuildUpdateSettingReq.encode(proto.GuildUpdateSettingReq.fromObject({ autoJoin })).finish()
    socket.send(proto.MsgId.MsgGuildUpdateSettingReq, body)
  }

  function setGuildRole(targetPlayerId: string, role: number) {
    const body = proto.GuildSetRoleReq.encode(proto.GuildSetRoleReq.fromObject({ targetPlayerId, role })).finish()
    socket.send(proto.MsgId.MsgGuildSetRoleReq, body)
  }

  function transferGuild(targetPlayerId: string) {
    const body = proto.GuildTransferReq.encode(proto.GuildTransferReq.fromObject({ targetPlayerId })).finish()
    socket.send(proto.MsgId.MsgGuildTransferReq, body)
  }

  function disbandGuild() {
    socket.send(proto.MsgId.MsgGuildDisbandReq)
  }

  // ==================== 排行榜操作 ====================
  function requestRankList(type: number = rankType.value, topN = 50) {
    rankType.value = type
    const body = proto.RankListReq.encode(proto.RankListReq.fromObject({ topN, rankType: type })).finish()
    socket.send(proto.MsgId.MsgRankListReq, body)
  }

  // ==================== 拍卖行操作 ====================
  function requestAuctionList(sortType: number = auctionSortType.value) {
    auctionSortType.value = sortType
    auctionLoading.value = true
    try {
      const body = proto.AuctionListReq.encode(proto.AuctionListReq.fromObject({ sortType })).finish()
      socket.send(proto.MsgId.MsgAuctionListReq, body)
    } catch {
      auctionLoading.value = false
      showToast('连接已断开，请重新登录', true)
    }
  }

  function createAuctionItem(score: number) {
    if (auctionSubmitting.value) {
      return
    }
    auctionSubmitting.value = true
    try {
      const body = proto.AuctionCreateReq.encode(proto.AuctionCreateReq.fromObject({ score })).finish()
      socket.send(proto.MsgId.MsgAuctionCreateReq, body)
    } catch {
      auctionSubmitting.value = false
      showToast('连接已断开，请重新登录', true)
    }
  }

  function cancelAuctionItem(itemId: string) {
    if (auctionSubmitting.value || !itemId) {
      return
    }
    auctionSubmitting.value = true
    try {
      const body = proto.AuctionCancelReq.encode(proto.AuctionCancelReq.fromObject({ itemId })).finish()
      socket.send(proto.MsgId.MsgAuctionCancelReq, body)
    } catch {
      auctionSubmitting.value = false
      showToast('连接已断开，请重新登录', true)
    }
  }

  function buyAuctionItem(itemId: string, expectedScore: number) {
    if (auctionSubmitting.value || !itemId) {
      return
    }
    auctionSubmitting.value = true
    try {
      const body = proto.AuctionBuyReq.encode(
        proto.AuctionBuyReq.fromObject({ itemId, expectedScore }),
      ).finish()
      socket.send(proto.MsgId.MsgAuctionBuyReq, body)
    } catch {
      auctionSubmitting.value = false
      showToast('连接已断开，请重新登录', true)
    }
  }

  // ==================== 统一协议下行分发 ====================
  function applyChatHistory(resp: ProtoView<proto.IChatHistoryResp>) {
    if (resp.code !== proto.ErrorCode.ErrOk) {
      return
    }
    const list = resp.messages || []
    if (resp.channel === proto.ChatChannel.ChatWorld) {
      worldChats.value = list
    } else if (resp.channel === proto.ChatChannel.ChatRoom) {
      roomChats.value = list
    } else if (resp.channel === proto.ChatChannel.ChatGuild) {
      if (resp.targetId === myGuild.value?.guildId) {
        guildChats.value = list
      }
    } else if (resp.channel === proto.ChatChannel.ChatPrivate && !resp.targetId) {
      for (const msg of list) rememberMessagePeer(msg)
    } else if (resp.channel === proto.ChatChannel.ChatPrivate && resp.targetId) {
      privateChats.value = {
        ...privateChats.value,
        [resp.targetId]: list,
      }
    }
  }

  function applyFriendList(resp: ProtoView<proto.IFriendListResp>) {
    if (resp.code === proto.ErrorCode.ErrOk) {
      friends.value = resp.friends || []
      sentTodayCount.value = resp.sentTodayCount || 0
      sentDailyLimit.value = resp.sentDailyLimit || globalConfig.friendDailySendLimit
      claimedTodayCount.value = resp.claimedTodayCount || 0
      claimedDailyLimit.value = resp.claimedDailyLimit || globalConfig.friendDailyClaimLimit
      pendingApplyCount.value = resp.pendingApplyCount || 0
    }
  }

  function applyGuildInfo(resp: ProtoView<proto.IGuildInfoResp>) {
    if (resp.code === proto.ErrorCode.ErrOk) {
      myGuild.value = resp.guild && resp.guild.guildId ? resp.guild : null
      if (myGuild.value) {
        requestChatHistory(proto.ChatChannel.ChatGuild)
      } else {
        requestGuildList()
      }
    }
  }

  function applyRankList(resp: ProtoView<proto.IRankListResp>) {
    if (resp.code === proto.ErrorCode.ErrOk) {
      rankType.value = resp.rankType || proto.RankType.RankScore
      rankEntries.value = resp.entries || []
      myRank.value = resp.myRank || 0
      myRankScore.value = String(resp.myScore ?? 0)
    }
  }

  function handleIncoming(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    const E = proto.ErrorCode

    switch (msgId) {
      case M.MsgHeartBeatResp: {
        const resp = decodeView(proto.HeartBeatResp, body)
        syncServerClock(resp.serverTime)
        break
      }

      case M.MsgGomokuReplayListResp: {
        replayHistory.receiveList(body, serverTimeMillis.value)
        break
      }
      case M.MsgGomokuReplayPlayResp: {
        replayHistory.receivePlay(body)
        break
      }
      case M.MsgGameTimeSyncPush: {
        syncServerClock(proto.GameTimeSyncPush.decode(body).serverTime)
        replayHistory.clockChanged(serverTimeMillis.value)
        break
      }

      case M.MsgAccountLoginResp: {
        const resp = decodeView(proto.AccountLoginResp, body)
        accountId.value = resp.accountId || ''
        stage.value = 'sector'
        requestSectorList()
        break
      }

      case M.MsgAccountFailPush: {
        const push = decodeView(proto.AccountFailPush, body)
        showToast(push.message || errorCodeText(push.code), true)
        break
      }

      case M.MsgAccountLogoutPush: {
        const push = decodeView(proto.AccountLogoutPush, body)
        kickedModalMessage.value = push.message || '账号已在其他设备登录，您已被迫下线'
        resetToLogin(false)
        break
      }

      case M.MsgSectorListResp: {
        const resp = decodeView(proto.SectorListResp, body)
        sectors.value = resp.sectors || []
        break
      }

      case M.MsgPlayerLoginResp: {
        const resp = decodeView(proto.PlayerLoginResp, body)
        if (resp.code !== E.ErrOk) {
          showToast(errorCodeText(resp.code), true)
          return
        }
        player.value = resp.player || null
        syncServerClock(resp.serverTime)
        break
      }

      case M.MsgPlayerLoginFinishPush: {
        const push = decodeView(proto.PlayerLoginFinishPush, body)
        if (push.inRoom && push.roomId) {
          roomId.value = push.roomId
          const gType = push.gameType ? push.gameType : proto.GameType.GameGomoku
          activeGameType.value = gType
          stage.value = 'room'
          showToast(
            gType === proto.GameType.GameDdz
              ? '检测到未结束的斗地主牌局，已为您自动重连'
              : gType === proto.GameType.GameMahjong
                ? '检测到未结束的麻将牌局，已为您自动重连'
                : gType === proto.GameType.GameFishing
                  ? '检测到未离场的深海捕鱼房间，已为您自动重连'
                  : '检测到未结束对局，已为您自动重连恢复棋盘',
          )
        } else {
          activeGameType.value = proto.GameType.GameUnknown
          stage.value = 'lobby'
        }
        break
      }

      case M.MsgPlayerDayChangedPush: {
        const push = decodeView(proto.PlayerDayChangedPush, body)
        syncServerClock(push.serverTime)
        if (push.player) {
          player.value = push.player
        }
        break
      }

      case M.MsgWorldChatHistoryPush: {
        const push = decodeView(proto.WorldChatHistoryPush, body)
        if (push.history) {
          applyChatHistory(push.history)
        }
        break
      }

      case M.MsgFriendListPush: {
        const push = decodeView(proto.FriendListPush, body)
        if (push.list) {
          applyFriendList(push.list)
        }
        break
      }

      case M.MsgGuildInfoPush: {
        const push = decodeView(proto.GuildInfoPush, body)
        if (push.info) {
          applyGuildInfo(push.info)
        }
        break
      }

      case M.MsgTaskUpdatePush: {
        taskPages.value = decodeView(proto.TaskUpdatePush, body).pages ?? []
        break
      }
      case M.MsgTaskListResp: {
        const response = decodeView(proto.TaskListResp, body)
        if (response.code === E.ErrOk) {
          taskPages.value = response.pages ?? []
        } else {
          showToast(errorCodeText(response.code), true)
        }
        break
      }
      case M.MsgTaskClaimResp: {
        const response = decodeView(proto.TaskClaimResp, body)
        claimingTask.value = false
        taskPages.value = response.pages ?? []
        if (response.code === E.ErrOk) {
          showToast('已领取 ' + String(response.addedBeans) + ' 豆')
        } else {
          showToast(errorCodeText(response.code), true)
        }
        break
      }
      case M.MsgActivityUpdatePush: {
        activityTabs.value = decodeView(proto.ActivityUpdatePush, body).tabs ?? []
        break
      }
      case M.MsgActivityListResp: {
        const response = decodeView(proto.ActivityListResp, body)
        if (response.code === E.ErrOk) {
          activityTabs.value = response.tabs ?? []
        } else {
          showToast(errorCodeText(response.code), true)
        }
        break
      }
      case M.MsgActivitySignResp: {
        const response = decodeView(proto.ActivitySignResp, body)
        claimingActivity.value = false
        activityTabs.value = response.tabs ?? []
        if (response.code === E.ErrOk) {
          showToast('签到成功，获得 ' + String(response.addedBeans) + ' 豆')
        } else {
          showToast(errorCodeText(response.code), true)
        }
        break
      }
      case M.MsgActivityTimeGiftClaimResp: {
        const response = decodeView(proto.ActivityTimeGiftClaimResp, body)
        claimingActivity.value = false
        activityTabs.value = response.tabs ?? []
        if (response.code === E.ErrOk) {
          showToast('已领取吉时茶礼 ' + String(response.addedBeans) + ' 豆')
        } else {
          showToast(errorCodeText(response.code), true)
        }
        break
      }
      case M.MsgShopShelfPush: {
        const push = decodeView(proto.ShopShelfPush, body)
        if (push.shelf) {
          shopShelf.value = push.shelf
        }
        break
      }

      case M.MsgPlayerInfoPush: {
        const push = decodeView(proto.PlayerInfoPush, body)
        if (push.player) {
          player.value = push.player
        }
        break
      }

      case M.MsgShopListResp: {
        const shopListResponse = decodeView(proto.ShopListResp, body)
        if (shopListResponse.shelf) {
          shopShelf.value = shopListResponse.shelf
        } else {
          showToast(errorCodeText(shopListResponse.code), true)
        }
        break
      }

      case M.MsgShopBuyResp: {
        const shopBuyResponse = decodeView(proto.ShopBuyResp, body)
        shopBuying.value = false
        if (shopBuyResponse.shelf) {
          shopShelf.value = shopBuyResponse.shelf
        }
        if (shopBuyResponse.code === E.ErrOk) {
          showToast('已到账 ' + String(shopBuyResponse.addedBeans) + ' 豆')
        } else {
          showToast(errorCodeText(shopBuyResponse.code), true)
        }
        break
      }

      case M.MsgGomokuMatchStartResp: {
        const resp = decodeView(proto.GomokuMatchStartResp, body)
        if (resp.code === E.ErrOk) {
          matching.value = true
          matchQueueSize.value = resp.queueSize || 1
          showToast(`已加入匹配队列（预扣 ${globalConfig.matchEntryFee} 豆）`)
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuMatchCancelResp: {
        const resp = decodeView(proto.GomokuMatchCancelResp, body)
        matching.value = false
        if (resp.code === E.ErrOk) {
          showToast(`已取消匹配并退还 ${globalConfig.matchEntryFee} 豆`)
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuMatchSuccessPush: {
        const push = decodeView(proto.GomokuMatchSuccessPush, body)
        matching.value = false
        roomId.value = push.roomId || ''
        activeGameType.value = proto.GameType.GameGomoku
        gameOverData.value = null
        incomingDrawOffer.value = null
        stage.value = 'room'
        showToast(`匹配成功！对手：${push.opponentName}`)
        break
      }

      case M.MsgGomokuRoomSnapshotPush: {
        const snap = decodeView(proto.GomokuRoomSnapshotPush, body)
        roomId.value = snap.roomId || ''
        activeGameType.value = proto.GameType.GameGomoku
        roomPlayers.value = snap.players || []
        board.value = snap.board && snap.board.length > 0
          ? [...snap.board]
          : new Array(globalConfig.boardSize * globalConfig.boardSize).fill(0)
        currentTurn.value = snap.currentTurn || proto.GomokuPieceColor.GomokuPieceBlack
        lastMove.value = snap.lastMove && snap.lastMove.step ? snap.lastMove : null
        totalSteps.value = snap.totalSteps || 0
        roomFinished.value = !!snap.finished
        pendingDrawOfferBy.value = snap.pendingDrawOfferBy || ''
        roomChats.value = snap.recentChats || []
        if (pendingDrawOfferBy.value && pendingDrawOfferBy.value !== myPlayerId.value) {
          const opp = roomPlayers.value.find((p) => p.brief?.playerId === pendingDrawOfferBy.value)
          incomingDrawOffer.value = {
            fromPlayerId: pendingDrawOfferBy.value,
            fromNickname: opp?.brief?.nickname || pendingDrawOfferBy.value,
          }
        } else {
          incomingDrawOffer.value = null
        }
        stage.value = 'room'
        break
      }

      case M.MsgGomokuMoveResp: {
        const resp = decodeView(proto.GomokuMoveResp, body)
        if (resp.code !== E.ErrOk) {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuMovePush: {
        const push = decodeView(proto.GomokuMovePush, body)
        if (push.move) {
          const x = push.move.x ?? 0
          const y = push.move.y ?? 0
          const idx = y * globalConfig.boardSize + x
          const nextBoard = [...board.value]
          nextBoard[idx] = push.move.color ?? 0
          board.value = nextBoard
          lastMove.value = push.move
          totalSteps.value = push.move.step ?? totalSteps.value + 1
        }
        currentTurn.value = push.nextTurn ?? proto.GomokuPieceColor.GomokuPieceNone
        pendingDrawOfferBy.value = ''
        incomingDrawOffer.value = null
        break
      }

      case M.MsgGomokuResignResp: {
        const resp = decodeView(proto.GomokuResignResp, body)
        if (resp.code !== E.ErrOk) {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuDrawOfferResp: {
        const resp = decodeView(proto.GomokuDrawOfferResp, body)
        if (resp.code === E.ErrOk) {
          pendingDrawOfferBy.value = myPlayerId.value
          showToast('已向对手发起求和，等待对方回应')
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuDrawOfferPush: {
        const push = decodeView(proto.GomokuDrawOfferPush, body)
        pendingDrawOfferBy.value = push.fromPlayerId || ''
        incomingDrawOffer.value = {
          fromPlayerId: push.fromPlayerId || '',
          fromNickname: push.fromNickname || '对手',
        }
        break
      }

      case M.MsgGomokuDrawRespondResp: {
        const resp = decodeView(proto.GomokuDrawRespondResp, body)
        if (resp.code !== E.ErrOk) {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGomokuDrawResultPush: {
        const push = decodeView(proto.GomokuDrawResultPush, body)
        pendingDrawOfferBy.value = ''
        incomingDrawOffer.value = null
        if (!push.accepted) {
          showToast('对手拒绝了求和请求')
        }
        break
      }

      case M.MsgGomokuGameOverPush: {
        const push = decodeView(proto.GomokuGameOverPush, body)
        roomFinished.value = true
        pendingDrawOfferBy.value = ''
        incomingDrawOffer.value = null
        gameOverData.value = push
        break
      }

      case M.MsgGomokuPlayerStatusPush: {
        const push = decodeView(proto.GomokuPlayerStatusPush, body)
        roomPlayers.value = roomPlayers.value.map((p) => {
          if (p.brief?.playerId === push.playerId) {
            return { ...p, online: !!push.online }
          }
          return p
        })
        if (push.playerId !== myPlayerId.value) {
          showToast(push.online ? '对手已重新连回房间' : '对手已离线（对局保留，等待重连）')
        }
        break
      }

      case M.MsgChatSendResp: {
        const resp = decodeView(proto.ChatSendResp, body)
        if (resp.code !== E.ErrOk) {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgChatMessagePush: {
        const push = decodeView(proto.ChatMessagePush, body)
        const msg = push.message
        if (!msg) {
          break
        }
        if (msg.channel === proto.ChatChannel.ChatGuild && msg.targetId !== myGuild.value?.guildId) {
          break
        }
        noteIncomingChat(msg)
        if (msg.channel === proto.ChatChannel.ChatWorld) {
          worldChats.value = [...worldChats.value, msg].slice(-globalConfig.chatHistoryLimit)
        } else if (msg.channel === proto.ChatChannel.ChatRoom) {
          roomChats.value = [...roomChats.value, msg].slice(-globalConfig.chatHistoryLimit)
        } else if (msg.channel === proto.ChatChannel.ChatGuild) {
          guildChats.value = [...guildChats.value, msg].slice(-globalConfig.chatHistoryLimit)
        } else if (msg.channel === proto.ChatChannel.ChatPrivate) {
          const peerId = msg.senderId === myPlayerId.value ? (msg.targetId || '') : (msg.senderId || '')
          if (peerId) {
            rememberMessagePeer(msg)
            const oldList = privateChats.value[peerId] || []
            privateChats.value = {
              ...privateChats.value,
              [peerId]: [...oldList, msg].slice(-globalConfig.chatHistoryLimit),
            }
          }
        }
        break
      }

      case M.MsgChatHistoryResp: {
        applyChatHistory(decodeView(proto.ChatHistoryResp, body))
        break
      }

      case M.MsgFriendListResp: {
        applyFriendList(decodeView(proto.FriendListResp, body))
        break
      }

      case M.MsgFriendApplyResp: {
        const resp = decodeView(proto.FriendApplyResp, body)
        if (resp.code === E.ErrOk) {
          showToast('好友申请已发送')
          requestFriendList()
          requestFriendRecommends()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendApplyListResp: {
        const resp = decodeView(proto.FriendApplyListResp, body)
        if (resp.code === E.ErrOk) {
          friendApplies.value = resp.applies || []
          pendingApplyCount.value = friendApplies.value.length
        }
        break
      }

      case M.MsgFriendHandleApplyResp: {
        const resp = decodeView(proto.FriendHandleApplyResp, body)
        if (resp.code === E.ErrOk) {
          showToast('已处理好友申请')
          requestFriendList()
          requestFriendApplies()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendDeleteResp: {
        const resp = decodeView(proto.FriendDeleteResp, body)
        if (resp.code === E.ErrOk) {
          showToast('已删除好友')
          requestFriendList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendSearchResp: {
        const resp = decodeView(proto.FriendSearchResp, body)
        if (resp.code === E.ErrOk) {
          friendSearchResults.value = resp.results || []
        }
        break
      }

      case M.MsgFriendRecommendResp: {
        const resp = decodeView(proto.FriendRecommendResp, body)
        if (resp.code === E.ErrOk) {
          friendRecommends.value = resp.recommends || []
        }
        break
      }

      case M.MsgFriendSendGiftResp: {
        const resp = decodeView(proto.FriendSendGiftResp, body)
        if (resp.code === E.ErrOk) {
          if (player.value) player.value.beans = resp.remainBeans
          sentTodayCount.value = resp.sentTodayCount || sentTodayCount.value
          showToast(`送礼成功（+${toNum(resp.addedBeans)} 豆）`)
          requestFriendList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendClaimGiftResp: {
        const resp = decodeView(proto.FriendClaimGiftResp, body)
        if (resp.code === E.ErrOk) {
          if (player.value) player.value.beans = resp.remainBeans
          claimedTodayCount.value = resp.claimedTodayCount || claimedTodayCount.value
          showToast(`领取好友礼物成功（+${toNum(resp.addedBeans)} 豆）`)
          requestFriendList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendOneKeyGiftResp: {
        const resp = decodeView(proto.FriendOneKeyGiftResp, body)
        if (resp.code === E.ErrOk) {
          if (player.value) player.value.beans = resp.remainBeans
          showToast(
            `一键领送完成：领取 ${resp.claimedCount || 0} 份(+${toNum(resp.claimedBeans)}豆)，` +
              `送出 ${resp.sentCount || 0} 份(+${toNum(resp.sentRewardBeans)}豆)`,
          )
          requestFriendList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFriendUpdatePush: {
        requestFriendList()
        requestFriendApplies()
        break
      }

      case M.MsgGuildInfoResp: {
        applyGuildInfo(decodeView(proto.GuildInfoResp, body))
        break
      }

      case M.MsgGuildListResp: {
        const resp = decodeView(proto.GuildListResp, body)
        if (resp.code === E.ErrOk) {
          guildList.value = resp.guilds || []
        }
        break
      }

      case M.MsgGuildCreateResp: {
        const resp = decodeView(proto.GuildCreateResp, body)
        if (resp.code === E.ErrOk && resp.guild) {
          myGuild.value = resp.guild
          showToast(`创建公会「${resp.guild.name}」成功`)
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGuildApplyResp: {
        const resp = decodeView(proto.GuildApplyResp, body)
        if (resp.code === E.ErrOk) {
          if (resp.joinedImmediately && resp.guild) {
            myGuild.value = resp.guild
            showToast(`已自动加入公会「${resp.guild.name}」`)
            requestChatHistory(proto.ChatChannel.ChatGuild)
          } else {
            showToast('入会申请已提交，等待管理员审批')
            requestGuildList()
          }
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGuildHandleApplyResp:
      case M.MsgGuildKickResp:
      case M.MsgGuildUpdateNoticeResp:
      case M.MsgGuildUpdateSettingResp:
      case M.MsgGuildSetRoleResp:
      case M.MsgGuildTransferResp: {
        const resp = decodeView(proto.GuildHandleApplyResp, body)
        if (resp.code === E.ErrOk) {
          showToast('公会操作成功')
          requestMyGuild()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGuildLeaveResp: {
        const resp = decodeView(proto.GuildLeaveResp, body)
        if (resp.code === E.ErrOk) {
          myGuild.value = null
          guildChats.value = []
          showToast('已退出公会')
          requestGuildList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGuildDisbandResp: {
        const resp = decodeView(proto.GuildDisbandResp, body)
        if (resp.code === E.ErrOk) {
          myGuild.value = null
          guildChats.value = []
          showToast('公会已解散')
          requestGuildList()
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgGuildUpdatePush: {
        const push = decodeView(proto.GuildUpdatePush, body)
        if (push.disbanded || push.kicked) {
          myGuild.value = null
          guildChats.value = []
          showToast(push.reason || (push.disbanded ? '公会已解散' : '您已被移出公会'), true)
          requestGuildList()
        } else if (push.guild && push.guild.guildId) {
          myGuild.value = push.guild
        }
        break
      }

      case M.MsgRankListResp: {
        applyRankList(decodeView(proto.RankListResp, body))
        break
      }

      case M.MsgAuctionListResp: {
        const resp = decodeView(proto.AuctionListResp, body)
        auctionLoading.value = false
        auctionLoaded.value = true
        if (resp.code === E.ErrOk) {
          auctionItems.value = resp.items || []
          auctionMyItems.value = resp.myItems || []
          auctionRecords.value = resp.records || []
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgAuctionCreateResp: {
        const resp = decodeView(proto.AuctionCreateResp, body)
        auctionSubmitting.value = false
        if (resp.code === E.ErrOk) {
          showToast(`上架成功！已挂出 ${resp.item?.score ?? 0} 积分商品`)
          requestAuctionList(auctionSortType.value)
        } else {
          showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgAuctionCancelResp: {
        const resp = decodeView(proto.AuctionCancelResp, body)
        auctionSubmitting.value = false
        if (resp.code === E.ErrOk) {
          showToast(`已下架商品，退回 ${resp.refundedScore ?? 0} 积分`)
          requestAuctionList(auctionSortType.value)
        } else {
          showToast(errorCodeText(resp.code), true)
          if (resp.code === E.AuctionItemNotFound) {
            requestAuctionList(auctionSortType.value)
          }
        }
        break
      }

      case M.MsgAuctionBuyResp: {
        const resp = decodeView(proto.AuctionBuyResp, body)
        auctionSubmitting.value = false
        if (resp.code === E.ErrOk) {
          showToast(`购买成功！消耗 ${String(resp.record?.beans ?? 0)} 豆，获得 ${resp.record?.score ?? 0} 积分`)
          requestAuctionList(auctionSortType.value)
        } else {
          showToast(errorCodeText(resp.code), true)
          if (resp.code === E.AuctionItemNotFound || resp.code === E.AuctionPriceMismatch) {
            requestAuctionList(auctionSortType.value)
          }
        }
        break
      }

      case M.MsgAuctionSoldPush: {
        const push = decodeView(proto.AuctionSoldPush, body)
        const count = push.records?.length ?? 0
        const totalBeans = String(push.totalBeans ?? 0)
        if (push.offlineSettled) {
          showToast(`离线期间售出 ${count} 件积分商品，已自动到账 ${totalBeans} 豆`)
        } else {
          const firstBuyer = push.records?.[0]?.buyerNickname || '棋手'
          showToast(`您的积分商品已被「${firstBuyer}」买走，自动到账 ${totalBeans} 豆`)
        }
        if (auctionLoaded.value) {
          requestAuctionList(auctionSortType.value)
        }
        break
      }

      default:
        break
    }
  }

  return {
    stage,
    replayHistory,
    connecting,
    portalUrl,
    lastLoginName,
    accountId,
    sectors,
    player,
    serverTimeMillis,
    toastMessage,
    toastIsError,
    kickedModalMessage,
    matching,
    matchQueueSize,
    activeGameType,
    sendProto,
    registerMessageListener,
    registerResetListener,
    registerClockListener,
    roomId,
    roomPlayers,
    board,
    currentTurn,
    lastMove,
    totalSteps,
    roomFinished,
    pendingDrawOfferBy,
    incomingDrawOffer,
    gameOverData,
    roomChats,
    worldChats,
    guildChats,
    privateChats,
    privatePeers,
    chatChannel,
    selectedPeer,
    openPrivateChat,
    unreadWorld,
    unreadGuild,
    unreadPeers,
    hasChatUnread,
    hasPrivateUnread,
    hasUnreadFriendChat,
    setVisibleChat,
    canClaimFriendGift,
    guildRole,
    pendingGuildApplies,
    friends,
    friendApplies,
    friendRecommends,
    friendSearchResults,
    sentTodayCount,
    sentDailyLimit,
    claimedTodayCount,
    claimedDailyLimit,
    pendingApplyCount,
    myGuild,
    guildList,
    rankType,
    rankEntries,
    myRank,
    myRankScore,
    myPlayerId,
    myRoomPlayer,
    opponentRoomPlayer,
    isMyTurn,
    showToast,
    resetToLogin,
    loginAccount,
    requestSectorList,
    enterSector,
    taskPages, claimingTask, hasTaskReward, requestTaskList, claimTask,
    activityTabs, claimingActivity, hasActivityReward, requestActivityList, claimActivitySign, claimActivityTimeGift,
    shopShelf, shopBuying, hasFreeShopItem, requestShopList, buyShopItem,
    startMatch,
    cancelMatch,
    makeMove,
    resignGame,
    offerDraw,
    respondDraw,
    leaveFinishedRoom,
    sendChat,
    requestChatHistory,
    requestFriendList,
    requestFriendApplies,
    requestFriendRecommends,
    searchFriend,
    applyFriend,
    handleFriendApply,
    deleteFriend,
    sendFriendGift,
    claimFriendGift,
    oneKeyFriendGift,
    requestMyGuild,
    requestGuildList,
    createGuild,
    applyGuild,
    handleGuildApply,
    kickGuildMember,
    leaveGuild,
    updateGuildNotice,
    updateGuildSetting,
    setGuildRole,
    transferGuild,
    disbandGuild,
    requestRankList,
    auctionSortType,
    auctionItems,
    auctionMyItems,
    auctionRecords,
    auctionLoading,
    auctionSubmitting,
    auctionLoaded,
    requestAuctionList,
    createAuctionItem,
    cancelAuctionItem,
    buyAuctionItem,
  }
})
