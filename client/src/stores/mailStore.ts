import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { getItemMeta } from '../config/itemCatalog'
import { useGameStore } from './gameStore'

export const MAIL_FLAG_READ = 1 << 0
export const MAIL_FLAG_CLAIMED = 1 << 1
export const MAIL_FLAG_LOCKED = 1 << 2
export const MAIL_FLAG_MARKED = 1 << 3
export const MAIL_FLAG_SHOW_ONLY = 1 << 4

export type MailItemView = ProtoView<proto.IMailInfo>

export function isMailRead(mail: MailItemView): boolean {
  return ((mail.flag ?? 0) & MAIL_FLAG_READ) !== 0
}
export function isMailClaimed(mail: MailItemView): boolean {
  return ((mail.flag ?? 0) & MAIL_FLAG_CLAIMED) !== 0
}
export function isMailLocked(mail: MailItemView): boolean {
  return ((mail.flag ?? 0) & MAIL_FLAG_LOCKED) !== 0
}
export function isMailMarked(mail: MailItemView): boolean {
  return ((mail.flag ?? 0) & MAIL_FLAG_MARKED) !== 0
}
export function isMailShowOnly(mail: MailItemView): boolean {
  return ((mail.flag ?? 0) & MAIL_FLAG_SHOW_ONLY) !== 0
}
export function hasClaimableReward(mail: MailItemView): boolean {
  return (mail.rewards?.length ?? 0) > 0 && !isMailShowOnly(mail) && !isMailClaimed(mail)
}

export const useMailStore = defineStore('mail', () => {
  const gameStore = useGameStore()

  const mails = ref<MailItemView[]>([])
  const unreadCount = ref(0)
  const unclaimedCount = ref(0)
  const maxInboxCount = ref(100)
  const loading = ref(false)
  const busy = ref(false)

  const hasNotice = computed(() => unreadCount.value > 0 || unclaimedCount.value > 0)

  function recomputeCountsFromList() {
    let unread = 0
    let unclaimed = 0
    for (const m of mails.value) {
      if (!isMailRead(m)) unread++
      if (hasClaimableReward(m)) unclaimed++
    }
    unreadCount.value = unread
    unclaimedCount.value = unclaimed
  }

  function upsertMail(mail: MailItemView) {
    const id = String(mail.mailId ?? '')
    if (!id) return
    const idx = mails.value.findIndex((m) => String(m.mailId) === id)
    if (idx >= 0) {
      mails.value[idx] = mail
    } else {
      mails.value.unshift(mail)
    }
    recomputeCountsFromList()
  }

  function requestList() {
    loading.value = true
    gameStore.sendProto(proto.MsgId.MsgMailListReq, proto.MailListReq.encode({}).finish())
  }

  function readMail(mailId: string) {
    gameStore.sendProto(proto.MsgId.MsgMailReadReq, proto.MailReadReq.encode({ mailId: mailId as never }).finish())
  }

  function toggleLock(mailId: string, locked: boolean) {
    gameStore.sendProto(
      proto.MsgId.MsgMailLockReq,
      proto.MailLockReq.encode({ mailId: mailId as never, locked }).finish(),
    )
  }

  function toggleMark(mailId: string, marked: boolean) {
    gameStore.sendProto(
      proto.MsgId.MsgMailMarkReq,
      proto.MailMarkReq.encode({ mailId: mailId as never, marked }).finish(),
    )
  }

  function claimMails(mailIds: string[] = []) {
    if (busy.value) return
    busy.value = true
    gameStore.sendProto(
      proto.MsgId.MsgMailClaimReq,
      proto.MailClaimReq.encode({ mailIds: mailIds as never }).finish(),
    )
  }

  function deleteMails(mailIds: string[] = []) {
    if (busy.value) return
    busy.value = true
    gameStore.sendProto(
      proto.MsgId.MsgMailDeleteReq,
      proto.MailDeleteReq.encode({ mailIds: mailIds as never }).finish(),
    )
  }

  function reset() {
    mails.value = []
    unreadCount.value = 0
    unclaimedCount.value = 0
    loading.value = false
    busy.value = false
  }

  gameStore.registerResetListener(reset)

  gameStore.registerMessageListener((msgId, body) => {
    switch (msgId) {
      case proto.MsgId.MsgMailSummaryPush: {
        const push = decodeView(proto.MailSummaryPush, body)
        unreadCount.value = push.unreadCount ?? 0
        unclaimedCount.value = push.unclaimedCount ?? 0
        break
      }
      case proto.MsgId.MsgMailListResp: {
        loading.value = false
        const resp = decodeView(proto.MailListResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        mails.value = resp.mails ?? []
        unreadCount.value = resp.unreadCount ?? 0
        unclaimedCount.value = resp.unclaimedCount ?? 0
        maxInboxCount.value = resp.maxInboxCount || 100
        break
      }
      case proto.MsgId.MsgMailReadResp: {
        const resp = decodeView(proto.MailReadResp, body)
        if (resp.code === proto.ErrorCode.ErrOk && resp.mail) {
          upsertMail(resp.mail)
        }
        break
      }
      case proto.MsgId.MsgMailLockResp: {
        const resp = decodeView(proto.MailLockResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        if (resp.mail) {
          upsertMail(resp.mail)
          gameStore.showToast(isMailLocked(resp.mail) ? '已锁定该邮件（免疫删除与自动淘汰）' : '已解锁该邮件')
        }
        break
      }
      case proto.MsgId.MsgMailMarkResp: {
        const resp = decodeView(proto.MailMarkResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        if (resp.mail) {
          upsertMail(resp.mail)
        }
        break
      }
      case proto.MsgId.MsgMailClaimResp: {
        busy.value = false
        const resp = decodeView(proto.MailClaimResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        for (const m of resp.updatedMails ?? []) {
          upsertMail(m)
        }
        const summary = (resp.rewards ?? [])
          .map((r) => `${getItemMeta(r.itemId ?? 0).name} ×${r.count ?? 0}`)
          .join('、')
        gameStore.showToast(`领取成功：${summary || '附件已入账'}`)
        break
      }
      case proto.MsgId.MsgMailDeleteResp: {
        busy.value = false
        const resp = decodeView(proto.MailDeleteResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        const deletedSet = new Set((resp.deletedMailIds ?? []).map((id) => String(id)))
        if (deletedSet.size > 0) {
          mails.value = mails.value.filter((m) => !deletedSet.has(String(m.mailId)))
          recomputeCountsFromList()
          gameStore.showToast(`已删除 ${deletedSet.size} 封邮件`)
        } else {
          gameStore.showToast('没有可一键删除的已读已领未锁定邮件')
        }
        break
      }
      case proto.MsgId.MsgMailUpdatePush: {
        const push = decodeView(proto.MailUpdatePush, body)
        if (push.mail) {
          upsertMail(push.mail)
        }
        unreadCount.value = push.unreadCount ?? unreadCount.value
        unclaimedCount.value = push.unclaimedCount ?? unclaimedCount.value
        break
      }
      case proto.MsgId.MsgMailDeletePush: {
        const push = decodeView(proto.MailDeletePush, body)
        const deletedSet = new Set((push.deletedMailIds ?? []).map((id) => String(id)))
        if (deletedSet.size > 0) {
          mails.value = mails.value.filter((m) => !deletedSet.has(String(m.mailId)))
        }
        unreadCount.value = push.unreadCount ?? unreadCount.value
        unclaimedCount.value = push.unclaimedCount ?? unclaimedCount.value
        break
      }
    }
  })

  return {
    mails,
    unreadCount,
    unclaimedCount,
    maxInboxCount,
    hasNotice,
    loading,
    busy,
    requestList,
    readMail,
    toggleLock,
    toggleMark,
    claimMails,
    deleteMails,
  }
})
