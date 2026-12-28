// The Developer options path in a phone maker's own Chinese words, for the mock location guide in Chinese (the steps'
// labels there are the maker's English ones). Read 2026-12-28; [the languages it is shown in, the lines]. A path not
// read on the maker's own page says so. Families without a Chinese page are left out.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
const CN = ['zh-CN'];
/** @type {Readonly<Record<string, [string[], string[]]>>} */
const PATHS = Object.freeze({
	// Xiaomi's verified account on web.vip.miui.com (postId 42491267); MIUI and its 7 taps: mi.com/tw/support/article/KA-17744;
	// "OS版本": a user post (50192746); the two USB switches: Xiaomi's notice of 2016 (postId 11861586)
	xiaomi: [CN, ['设置 > 我的设备 > 全部参数与信息 > 系统版本（连续多次点击），然后 设置 > 更多设置 > 开发者选项。',
		'“系统版本”在 MIUI 上显示为“MIUI版本”（点击 7 次）；据小米社区用户的帖子，在小米澎湃OS 上显示为“OS版本”。',
		'“USB安装”和“USB调试（安全设置）”需要登录小米账号（小米 2016 年的公告）。本应用不需要打开这两项。']],
	// samsung.com.cn/support (galaxy-j3-2017 ... how-can-i-activate-developer-options, 2020-09-04)
	samsung: [CN, ['设置 > 关于手机 > 软件信息 > 版本号（连续点击 7 次），然后返回 设置 > 开发者选项（三星中国网页，Android 7）。']],
	// support.oppo.com/cn (SI2105995), open.oppomobile.com (13046); realme.com/cn/support/kw/doc/2027339
	oppo: [CN, ['OPPO：设置 > 关于本机（关于手机）> 版本信息 > 版本号（连续点击 7 次），然后 设置 > 其他设置（系统设置）> 开发者选项。',
		'realme：设置 > 关于手机 > 版本信息 > 版本号（连续点击 7 次），然后 设置 > 系统与更新 / 系统设置 / 其他设置 > 开发者选项。']],
	// vivo.com.cn/instructions (X200, Android 16; Y37, Android 14); iQOO: kefu.vivo.com.cn, 2021 (both ways to the version)
	vivo: [CN, ['设置 > 关于手机 > 版本信息 > 软件版本号（连续点击 7 次），然后 设置 > 系统管理与升级 > 开发者选项。']],
	iqoo: [CN, ['设置 > 系统管理 > 关于手机（或 设置 > 我的设备 > 更多参数）> 软件版本号（连续点击 7 次），然后 设置 > 系统管理 > 开发者选项（vivo 客服网页，2021 年）。']],
	// consumer.huawei.com/cn/support (zh-cn00407281, zh-cn02842747); Honor: honor.com/cn/support/content/zh-cn15808494
	honor_huawei: [CN, ['华为 HarmonyOS 5 及更高版本：设置 > 设备型号 > 软件版本号（连续点击 7 次），然后 设置 > 系统 > 开发者选项。',
		'华为 HarmonyOS 2 至 4：设置 > 关于手机 > HarmonyOS 版本号（连续点击 7 次），然后 设置 > 系统和更新 > 开发人员选项。',
		'荣耀：设置 > 关于手机 / 关于平板电脑 > 版本号（连续点击 7 次），然后 设置 > 系统和更新 > 开发人员选项。']],
	// lenovo.com.cn/wiki/article-196528.html (Xiaoxin Pad)
	lenovo: [CN, ['小新 Pad：设置 > 关于平板 > ZUI版本号（连续点击 7 次），然后 设置 > 通用设置 > 开发者选项。其他型号的路径可能不同。']],
	// support.nothing.tech/hc/zh-cn (47859561993873)
	nothing: [CN, ['设置 > 关于手机 > 软件信息 > 内部版本号（连续点击 7 次），然后 设置 > 系统 > 开发者选项。']],
	// store.sony.com.tw/xperia/service.aspx (Android 8)
	sony: [['zh-TW', 'zh-HK'], ['設定 > 系統 > 關於手機 > 版本號碼（連點 7 次），然後 設定 > 系統 > 開發人員選項（Sony 台灣網頁，Android 8）。']],
});

/** The lines for a phone family in this language, or none. @param {string} id @param {string} lang @returns {string[]} */
export function zhPath(id, lang) {
	const p = Object.prototype.hasOwnProperty.call(PATHS, id) ? PATHS[id] : null;
	return p !== null && p[0].includes(lang) ? p[1] : [];
}
export const ZH_PATH_IDS = Object.freeze(Object.keys(PATHS));
