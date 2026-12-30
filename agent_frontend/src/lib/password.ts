import { sha256Hex } from './sha256'

/**
 * 提交给后端的密码凭据：sha256("zsb.web.v1:" + 密码)，64 位 hex。
 *
 * 目的：请求体、抓包、代理日志、后端访问日志里都不会出现明文密码。
 * 盐是固定的版本串，不用用户名：改密码时用户只填邮箱，
 * 浏览器手上没有用户名，只有固定盐才能在登录和重置两处算出同一个值。
 * 同一个密码在不同账号下散列相同这点不影响安全性——库里存的是后端
 * 另加的按用户随机盐（密码学散列），这里只负责不让明文出浏览器。
 *
 * 必须配 HTTPS：抓到这个 hex 就能直接重放；后端收到非 64 位 hex 直接 401。
 */
export function clientPasswordHash(password: string): Promise<string> {
  return sha256Hex(`zsb.web.v1:${password}`)
}
