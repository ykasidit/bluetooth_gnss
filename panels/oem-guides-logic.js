// The menu paths per phone family for the mock location guide (research 2026-12-06): the source since phase 8
// (generated before by tool/export_oem_guides.dart from lib/oem_guides.dart, which held the sources per family:
// read it in the git history, `git show ef87927:lib/oem_guides.dart`).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export const MOCK_LABEL = "Select mock location app";
export const OEM_GUIDES = Object.freeze([
	{
		"id": "samsung",
		"name": "Samsung Galaxy",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Software information",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On a Galaxy Tab the page is called About tablet.",
			"Developer options is the last item of the main Settings list."
		],
		"ja": "",
		"notes": [
			"Tap slowly, about once a second: some Galaxy phones ignore fast taps.",
			"So that the connection is not stopped in the background: Settings > Battery > Background usage limits > Never auto sleeping apps > add Bluetooth GNSS."
		],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "Turn on the Developer options menu on your Galaxy phone",
				"by": "Samsung",
				"url": "https://www.samsung.com/us/support/answer/ANS10003430/",
				"step": 1
			},
			{
				"kind": "video",
				"title": "How to turn on Developer Options menu on your Galaxy Smartphone",
				"by": "YouTube: Samsung UK",
				"url": "https://www.youtube.com/watch?v=7817x7VsK1Y",
				"step": 1
			},
			{
				"kind": "video",
				"title": "How to Enable Developer Options on Samsung Galaxy Phone",
				"by": "YouTube: Gauging Gadgets",
				"url": "https://www.youtube.com/watch?v=Wp3BkAoaKBs",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "google",
		"name": "Google Pixel",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On a Pixel Tablet the page is called About tablet."
		],
		"ja": "",
		"notes": [],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "Configure on-device developer options (also lists Select mock location app)",
				"by": "Android Developers",
				"url": "https://developer.android.com/studio/debug/dev-options",
				"step": 0
			},
			{
				"kind": "video",
				"title": "GOOGLE Pixel 10a - How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=wsDVNk-U_jo",
				"step": 1
			},
			{
				"kind": "video",
				"title": "Android 16: How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=1gqLqvnYUYI",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "xiaomi",
		"name": "Xiaomi / Redmi / POCO (HyperOS)",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "OS version",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "Additional settings",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"If OS version is not on About phone, open Detailed info and specs first.",
			"Keep tapping until the message says Developer options are on: some models need up to 10 taps."
		],
		"ja": "",
		"notes": [
			"Optimising the phone with the Security app can hide Developer options again; then repeat step 1."
		],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "How to enable/disable the developer options",
				"by": "Xiaomi",
				"url": "https://www.mi.com/global/support/faq/details/KA-168765",
				"step": 1
			},
			{
				"kind": "guide",
				"title": "How to turn on Developer options on the Xiaomi 14T Pro",
				"by": "Xiaomi",
				"url": "https://www.mi.com/global/support/faq/details/KA-503358/",
				"step": 0
			},
			{
				"kind": "video",
				"title": "Xiaomi 14T: How to enable and disable the Developer Options at HyperOS 2.0",
				"by": "YouTube: phonesandmore",
				"url": "https://www.youtube.com/watch?v=2cmfAQZ1IJM",
				"step": 1
			},
			{
				"kind": "video",
				"title": "REDMI Note 15 Pro+ 5G - How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=T1CviU1riRg",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "xiaomi_miui",
		"name": "Xiaomi / Redmi / POCO (MIUI)",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "MIUI version",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "Additional settings",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"If MIUI version is not on About phone, open Detailed info and specs first."
		],
		"ja": "",
		"notes": [
			"Optimising the phone with the Security app can hide Developer options again; then repeat step 1."
		],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "How to enable/disable the developer options",
				"by": "Xiaomi",
				"url": "https://www.mi.com/global/support/faq/details/KA-168765",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "oppo",
		"name": "OPPO / realme / OnePlus",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About device",
				"taps": 1
			},
			{
				"label": "Version",
				"taps": 1
			},
			{
				"label": "Version No.",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System & update",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"ColorOS 13 and older, realme UI 6 and older: the row to tap is Build number, on the same Version page.",
			"ColorOS 13-14: Developer options is under Settings > Additional Settings. ColorOS 12: Settings > System settings.",
			"OnePlus: Settings > About device > Version > Build number, then Settings > System & updates > Developer options (not confirmed by OnePlus)."
		],
		"ja": "",
		"notes": [],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "How to Enable USB Debugging on OPPO Phone (Developer options steps)",
				"by": "OPPO",
				"url": "https://support.oppo.com/en/self-service/#/articleDetail/?aid=neu9332",
				"step": 0
			},
			{
				"kind": "guide",
				"title": "How to check your phone version number",
				"by": "realme",
				"url": "https://www.realme.com/in/support/kw/doc/2060712",
				"step": 1
			},
			{
				"kind": "video",
				"title": "OPPO Reno 15 - How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=GV_WwAFCnpE",
				"step": 1
			},
			{
				"kind": "video",
				"title": "OnePlus 15 - How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=OWqmKeeuL9w",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "vivo",
		"name": "vivo",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Software information",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On some versions the row to tap is Software version, on the same page.",
			"Older versions: Settings > About phone > Build number.",
			"Some versions list Developer options under Settings > System management."
		],
		"ja": "",
		"notes": [],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "vivo user manual (PDF): Developer options",
				"by": "vivo",
				"url": "https://asia-exstatic-vivofs.vivo.com/PSee2l50xoirPK7y/1709715366998/f9532f1c8e2f58c1c7f9b8a7cfeba7bc.pdf",
				"step": 1
			},
			{
				"kind": "video",
				"title": "How to Enable Developer Options on vivo X300 FE",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=e7MMzc6Noc8",
				"step": 1
			},
			{
				"kind": "video",
				"title": "VIVO Y31 - How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=35m4q9aBsoU",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "iqoo",
		"name": "iQOO",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Version info",
				"taps": 1
			},
			{
				"label": "Software version",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System management",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"About phone is the last item in Settings; Version info is near the bottom of About phone.",
			"If Developer options is not under System management, type Developer options in Search settings at the top of Settings."
		],
		"ja": "",
		"notes": [
			"Step 1 was checked on the app author's own iQOO phone (Android 16): the phone says \"Developer options displayed\" after the seventh tap."
		],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "motorola",
		"name": "Motorola",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On some models About phone is under Settings > System."
		],
		"ja": "",
		"notes": [],
		"fromMaker": true,
		"links": [],
		"shots": []
	},
	{
		"id": "amazon",
		"name": "Amazon Fire tablet",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "Device Options",
				"taps": 1
			},
			{
				"label": "About Fire Tablet",
				"taps": 1
			},
			{
				"label": "Serial Number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "Device Options",
				"taps": 1
			},
			{
				"label": "Developer Options",
				"taps": 1
			}
		],
		"alsoTry": [
			"Check first whether Developer Options is already listed under Device Options."
		],
		"ja": "",
		"notes": [
			"Fire tablets have no Build number row: the row to tap is Serial Number.",
			"Amazon's pages do not name the mock location row. On Fire OS it may be worded differently; look for \"mock location\" in Developer Options."
		],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "Connect to Fire Tablet through ADB (Developer Options steps)",
				"by": "Amazon",
				"url": "https://developer.amazon.com/docs/fire-tablets/connecting-adb-to-device.html",
				"step": 1
			},
			{
				"kind": "video",
				"title": "How to Enable USB Debugging on your Amazon Tablet",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=xpyKu92bBCE",
				"step": 1
			}
		],
		"shots": []
	},
	{
		"id": "sony",
		"name": "Sony Xperia",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"If About phone is not on the first Settings page, open Settings > System > About phone."
		],
		"ja": "日本語の画面: 設定 > デバイス情報 > ビルド番号 (7回タップ)、次に 設定 > システム > 開発者向けオプション > 仮の現在地情報アプリを選択",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "sharp",
		"name": "Sharp AQUOS",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"Older AQUOS: Settings > System > About phone > Build number.",
			"AQUOS wish: Developer options is under Settings > System > Advanced."
		],
		"ja": "日本語の画面: 設定 > デバイス情報 > ビルド番号 (7回タップ)、次に 設定 > システム > 開発者向けオプション > 仮の現在地情報アプリを選択",
		"notes": [
			"With a screen lock other than None or Swipe, the phone asks you to unlock it after the 7th tap."
		],
		"fromMaker": true,
		"links": [],
		"shots": []
	},
	{
		"id": "honor_huawei",
		"name": "Honor / Huawei",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System & updates",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On a tablet the page is called About tablet."
		],
		"ja": "",
		"notes": [
			"Huawei: Developer options cannot be turned on in a second user, in PrivateSpace or while Digital Balance is on.",
			"If the Open About phone button does nothing, open Settings yourself."
		],
		"fromMaker": true,
		"links": [],
		"shots": []
	},
	{
		"id": "lenovo",
		"name": "Lenovo tablet",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About tablet",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On some newer tablets Build number is inside About tablet > Software information."
		],
		"ja": "",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "kyocera",
		"name": "Kyocera",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [],
		"ja": "日本語の画面: 設定 > デバイス情報 > ビルド番号 (7回タップ)、次に 設定 > システム > 開発者向けオプション > 仮の現在地情報アプリを選択",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "fcnt",
		"name": "arrows (FCNT)",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [],
		"ja": "日本語の画面: 設定 > デバイス情報 > ビルド番号 (7回タップ)、次に 設定 > システム > 開発者向けオプション > 仮の現在地情報アプリを選択",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "nothing",
		"name": "Nothing / CMF",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Nothing OS",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"Older Nothing OS: Settings > About phone > Software info > Build number."
		],
		"ja": "",
		"notes": [],
		"fromMaker": true,
		"links": [],
		"shots": []
	},
	{
		"id": "transsion",
		"name": "Tecno / Infinix / itel",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "My Phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"Other models: Settings > System > About device > Build number."
		],
		"ja": "",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "hmd",
		"name": "Nokia / HMD",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [],
		"ja": "",
		"notes": [],
		"fromMaker": false,
		"links": [],
		"shots": []
	},
	{
		"id": "generic",
		"name": "Android (most phones)",
		"unlock": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "About phone",
				"taps": 1
			},
			{
				"label": "Build number",
				"taps": 7
			}
		],
		"devopts": [
			{
				"label": "Settings",
				"taps": 1
			},
			{
				"label": "System",
				"taps": 1
			},
			{
				"label": "Developer options",
				"taps": 1
			}
		],
		"alsoTry": [
			"On a tablet the page is called About tablet."
		],
		"ja": "",
		"notes": [
			"If you cannot find these rows, use the search box at the top of Settings and type \"Build number\", then \"mock location\"."
		],
		"fromMaker": true,
		"links": [
			{
				"kind": "guide",
				"title": "How to Enable Developer Mode Settings on Your Device",
				"by": "Android",
				"url": "https://www.android.com/intl/en_uk/articles/enable-android-developer-settings/",
				"step": 1
			},
			{
				"kind": "guide",
				"title": "Configure on-device developer options (also lists Select mock location app)",
				"by": "Android Developers",
				"url": "https://developer.android.com/studio/debug/dev-options",
				"step": 0
			},
			{
				"kind": "video",
				"title": "Android 16: How to Enable Developer Options",
				"by": "YouTube: HardReset.Info",
				"url": "https://www.youtube.com/watch?v=1gqLqvnYUYI",
				"step": 1
			}
		],
		"shots": []
	}
]);
