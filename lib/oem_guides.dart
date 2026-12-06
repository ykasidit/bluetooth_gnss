// The menu paths per phone family, for the mock-location guide. Pure data and detection:
// no Flutter, so tests check every family.
// Researched 2026-12-06 from the makers' help pages, carrier manuals and AOSP source (sources per
// family). English labels; a phone in another language shows them translated. `fromMaker` is
// false when the maker's own pages did not confirm the path: the guide then says so.

class Tap {
  final String label;
  final int taps;
  const Tap(this.label, [this.taps = 1]);
}

enum LinkKind { guide, video }

/// A page outside the app: the maker's own guide, or a video from the maker or a long-running
/// help channel. [step] 1 = unlock Developer options, 2 = choose the mock location app, 0 = both.
class GuideLink {
  final LinkKind kind;
  final String title;
  final String by; // who published it, as shown: "Samsung", "YouTube: Samsung Care"
  final String url;
  final int step;
  const GuideLink(this.kind, this.title, this.by, this.url, {this.step = 1});
}

/// A real screenshot bundled with the app, under a licence that allows it ([credit] is shown).
class GuideShot {
  final String asset;
  final String caption;
  final String credit;
  final int step;
  const GuideShot(this.asset, this.caption, this.credit, {this.step = 1});
}

class OemGuide {
  final String id;
  final String name;
  final List<Tap> unlock; // from the Settings app to the row tapped 7 times
  final List<Tap> devopts; // from the Settings app to Developer options
  final List<String> alsoTry; // other versions of the same skin: whole sentences
  final String ja; // the path in Japanese, for phones sold in Japan
  final List<String> notes;
  final bool fromMaker;
  final List<String> sources;
  final List<GuideLink> links;
  final List<GuideShot> shots;
  const OemGuide({
    required this.id,
    required this.name,
    required this.unlock,
    required this.devopts,
    this.alsoTry = const [],
    this.ja = "",
    this.notes = const [],
    this.fromMaker = true,
    this.sources = const [],
    this.links = const [],
    this.shots = const [],
  });

  List<GuideLink> linksFor(int step) => [
        for (final l in links)
          if (l.step == step || l.step == 0) l
      ];
  List<GuideShot> shotsFor(int step) => [
        for (final x in shots)
          if (x.step == step) x
      ];

  String get unlockText => _pathText(unlock);
  String get devoptsText => _pathText(devopts);
}

/// The row is the AOSP string on every phone checked; its section differs by Android version.
const mockLabel = "Select mock location app";

/// Where the mock app row is, from AOSP development_settings.xml per release. Skins may differ.
String mockWhere(int sdk) {
  if (sdk >= 31) {
    return "On Android 12 and later Google lists \"$mockLabel\" in the Location section of Developer options; scroll down to it. Google's Android Developers page still shows it under Debugging, so look there too.";
  }
  if (sdk >= 29) {
    return "On Android 10 and 11 Google lists \"$mockLabel\" in the Debugging section of Developer options; scroll down to it.";
  }
  return "Scroll down Developer options to \"$mockLabel\".";
}

String _pathText(List<Tap> p) => p.map((t) => t.taps > 1 ? "tap ${t.label} ${t.taps} times" : t.label).join(" > ");

/// Android as Google documents it; the fallback for any phone not listed.
const genericGuide = OemGuide(
  id: "generic",
  name: "Android (most phones)",
  unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
  devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
  alsoTry: ["On a tablet the page is called About tablet."],
  notes: ["If you cannot find these rows, use the search box at the top of Settings and type \"Build number\", then \"mock location\"."],
  links: [
    GuideLink(LinkKind.guide, "How to Enable Developer Mode Settings on Your Device", "Android",
        "https://www.android.com/intl/en_uk/articles/enable-android-developer-settings/"),
    GuideLink(LinkKind.guide, "Configure on-device developer options (also lists Select mock location app)", "Android Developers",
        "https://developer.android.com/studio/debug/dev-options",
        step: 0),
    GuideLink(LinkKind.video, "Android 16: How to Enable Developer Options", "YouTube: HardReset.Info",
        "https://www.youtube.com/watch?v=1gqLqvnYUYI"),
  ],
  sources: [
    "https://developer.android.com/studio/debug/dev-options",
    "https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/main/res/xml/development_settings.xml",
  ],
);

const _jaStock = "日本語の画面: 設定 > デバイス情報 > ビルド番号 (7回タップ)、次に 設定 > システム > 開発者向けオプション > 仮の現在地情報アプリを選択";

const List<OemGuide> oemGuides = [
  OemGuide(
    id: "samsung",
    name: "Samsung Galaxy",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Software information"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("Developer options")],
    alsoTry: ["On a Galaxy Tab the page is called About tablet.", "Developer options is the last item of the main Settings list."],
    notes: [
      "Tap slowly, about once a second: some Galaxy phones ignore fast taps.",
      "So that the connection is not stopped in the background: Settings > Battery > Background usage limits > Never auto sleeping apps > add Bluetooth GNSS.",
    ],
    links: [
      GuideLink(LinkKind.guide, "Turn on the Developer options menu on your Galaxy phone", "Samsung",
          "https://www.samsung.com/us/support/answer/ANS10003430/"),
      GuideLink(LinkKind.video, "How to turn on Developer Options menu on your Galaxy Smartphone", "YouTube: Samsung UK",
          "https://www.youtube.com/watch?v=7817x7VsK1Y"),
      GuideLink(LinkKind.video, "How to Enable Developer Options on Samsung Galaxy Phone", "YouTube: Gauging Gadgets",
          "https://www.youtube.com/watch?v=Wp3BkAoaKBs"),
    ],
    sources: [
      "https://www.samsung.com/us/support/answer/ANS10003430/",
      "https://www.samsung.com/ca/support/mobile-devices/galaxy-phone-developer-options/",
    ],
  ),
  OemGuide(
    id: "google",
    name: "Google Pixel",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["On a Pixel Tablet the page is called About tablet."],
    links: [
      GuideLink(LinkKind.guide, "Configure on-device developer options (also lists Select mock location app)", "Android Developers",
          "https://developer.android.com/studio/debug/dev-options",
          step: 0),
      GuideLink(LinkKind.video, "GOOGLE Pixel 10a - How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=wsDVNk-U_jo"),
      GuideLink(LinkKind.video, "Android 16: How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=1gqLqvnYUYI"),
    ],
    sources: [
      "https://developer.android.com/studio/debug/dev-options",
      "https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/main/res/xml/development_settings.xml",
    ],
  ),
  OemGuide(
    id: "xiaomi",
    name: "Xiaomi / Redmi / POCO (HyperOS)",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("OS version", 7)],
    devopts: [Tap("Settings"), Tap("Additional settings"), Tap("Developer options")],
    alsoTry: [
      "If OS version is not on About phone, open Detailed info and specs first.",
      "Keep tapping until the message says Developer options are on: some models need up to 10 taps.",
    ],
    notes: ["Optimising the phone with the Security app can hide Developer options again; then repeat step 1."],
    links: [
      GuideLink(LinkKind.guide, "How to enable/disable the developer options", "Xiaomi",
          "https://www.mi.com/global/support/faq/details/KA-168765"),
      GuideLink(LinkKind.guide, "How to turn on Developer options on the Xiaomi 14T Pro", "Xiaomi",
          "https://www.mi.com/global/support/faq/details/KA-503358/",
          step: 0),
      GuideLink(LinkKind.video, "Xiaomi 14T: How to enable and disable the Developer Options at HyperOS 2.0", "YouTube: phonesandmore",
          "https://www.youtube.com/watch?v=2cmfAQZ1IJM"),
      GuideLink(LinkKind.video, "REDMI Note 15 Pro+ 5G - How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=T1CviU1riRg"),
    ],
    sources: [
      "https://www.mi.com/global/support/faq/details/KA-168765",
      "https://www.mi.com/global/support/faq/details/KA-503358/",
    ],
  ),
  OemGuide(
    id: "xiaomi_miui",
    name: "Xiaomi / Redmi / POCO (MIUI)",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("MIUI version", 7)],
    devopts: [Tap("Settings"), Tap("Additional settings"), Tap("Developer options")],
    alsoTry: ["If MIUI version is not on About phone, open Detailed info and specs first."],
    notes: ["Optimising the phone with the Security app can hide Developer options again; then repeat step 1."],
    links: [
      GuideLink(LinkKind.guide, "How to enable/disable the developer options", "Xiaomi",
          "https://www.mi.com/global/support/faq/details/KA-168765"),
    ],
    sources: ["https://www.mi.com/global/support/faq/details/KA-168765"],
  ),
  OemGuide(
    id: "oppo",
    name: "OPPO / realme / OnePlus",
    unlock: [Tap("Settings"), Tap("About device"), Tap("Version"), Tap("Version No.", 7)],
    devopts: [Tap("Settings"), Tap("System & update"), Tap("Developer options")],
    alsoTry: [
      "ColorOS 13 and older, realme UI 6 and older: the row to tap is Build number, on the same Version page.",
      "ColorOS 13-14: Developer options is under Settings > Additional Settings. ColorOS 12: Settings > System settings.",
      "OnePlus: Settings > About device > Version > Build number, then Settings > System & updates > Developer options (not confirmed by OnePlus).",
    ],
    links: [
      GuideLink(LinkKind.guide, "How to Enable USB Debugging on OPPO Phone (Developer options steps)", "OPPO",
          "https://support.oppo.com/en/self-service/#/articleDetail/?aid=neu9332",
          step: 0),
      GuideLink(LinkKind.guide, "How to check your phone version number", "realme", "https://www.realme.com/in/support/kw/doc/2060712"),
      GuideLink(LinkKind.video, "OPPO Reno 15 - How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=GV_WwAFCnpE"),
      GuideLink(LinkKind.video, "OnePlus 15 - How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=OWqmKeeuL9w"),
    ],
    sources: [
      "https://support.oppo.com/en/self-service/#/articleDetail/?aid=neu9332",
      "https://www.realme.com/in/support/kw/doc/2060712",
    ],
  ),
  OemGuide(
    id: "vivo",
    name: "vivo",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Software information"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: [
      "On some versions the row to tap is Software version, on the same page.",
      "Older versions: Settings > About phone > Build number.",
      "Some versions list Developer options under Settings > System management.",
    ],
    // vivo's 2024 manual gives both paths: Software information > Build number, then Settings > System
    links: [
      GuideLink(LinkKind.guide, "vivo user manual (PDF): Developer options", "vivo",
          "https://asia-exstatic-vivofs.vivo.com/PSee2l50xoirPK7y/1709715366998/f9532f1c8e2f58c1c7f9b8a7cfeba7bc.pdf"),
      GuideLink(LinkKind.video, "How to Enable Developer Options on vivo X300 FE", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=e7MMzc6Noc8"),
      GuideLink(LinkKind.video, "VIVO Y31 - How to Enable Developer Options", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=35m4q9aBsoU"),
    ],
    sources: [
      "https://asia-exstatic-vivofs.vivo.com/PSee2l50xoirPK7y/1709715366998/f9532f1c8e2f58c1c7f9b8a7cfeba7bc.pdf",
    ],
  ),
  // iQOO phones are made by vivo (Build.MANUFACTURER "vivo", BRAND "iQOO"); step 1 is from
  // screenshots of the owner's iQOO, Android 16, Dec 2026 (I2405).
  OemGuide(
    id: "iqoo",
    name: "iQOO",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Version info"), Tap("Software version", 7)],
    devopts: [Tap("Settings"), Tap("System management"), Tap("Developer options")],
    alsoTry: [
      "About phone is the last item in Settings; Version info is near the bottom of About phone.",
      "If Developer options is not under System management, type Developer options in Search settings at the top of Settings.",
    ],
    notes: [
      "Step 1 was checked on the app author's own iQOO phone (Android 16): the phone says \"Developer options displayed\" after the seventh tap.",
    ],
    fromMaker: false,
    sources: [
      "https://asia-exstatic-vivofs.vivo.com/PSee2l50xoirPK7y/1709715366998/f9532f1c8e2f58c1c7f9b8a7cfeba7bc.pdf",
    ],
  ),
  OemGuide(
    id: "motorola",
    name: "Motorola",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["On some models About phone is under Settings > System."],
    sources: ["https://en-us.support.motorola.com/app/answers/detail/a_id/160067/~/developer-options"],
  ),
  OemGuide(
    id: "amazon",
    name: "Amazon Fire tablet",
    unlock: [Tap("Settings"), Tap("Device Options"), Tap("About Fire Tablet"), Tap("Serial Number", 7)],
    devopts: [Tap("Settings"), Tap("Device Options"), Tap("Developer Options")],
    alsoTry: ["Check first whether Developer Options is already listed under Device Options."],
    notes: [
      "Fire tablets have no Build number row: the row to tap is Serial Number.",
      "Amazon's pages do not name the mock location row. On Fire OS it may be worded differently; look for \"mock location\" in Developer Options.",
    ],
    links: [
      GuideLink(LinkKind.guide, "Connect to Fire Tablet through ADB (Developer Options steps)", "Amazon",
          "https://developer.amazon.com/docs/fire-tablets/connecting-adb-to-device.html"),
      GuideLink(LinkKind.video, "How to Enable USB Debugging on your Amazon Tablet", "YouTube: HardReset.Info",
          "https://www.youtube.com/watch?v=xpyKu92bBCE"),
    ],
    sources: ["https://developer.amazon.com/docs/fire-tablets/connecting-adb-to-device.html"],
  ),
  OemGuide(
    id: "sony",
    name: "Sony Xperia",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["If About phone is not on the first Settings page, open Settings > System > About phone."],
    ja: _jaStock,
    fromMaker: false, // Sony's guide shows where Build number is, not the 7 taps or Developer options
    sources: [
      "https://helpguide.sony.net/mobile/xperia-1m7/v1/en/print.pdf",
      "https://otasuke-robot.front.smt.docomo.ne.jp/android/option.html",
    ],
  ),
  OemGuide(
    id: "sharp",
    name: "Sharp AQUOS",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: [
      "Older AQUOS: Settings > System > About phone > Build number.",
      "AQUOS wish: Developer options is under Settings > System > Advanced.",
    ],
    ja: _jaStock,
    notes: ["With a screen lock other than None or Swipe, the phone asks you to unlock it after the 7th tap."],
    sources: [
      "https://www.softbank.jp/mobile/support/manual/smartphone/aquos-sense9/detail/136612/",
      "https://k-tai.sharp.co.jp/support/developers/android11_betaprogram/download.html",
    ],
  ),
  OemGuide(
    id: "honor_huawei",
    name: "Honor / Huawei",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System & updates"), Tap("Developer options")],
    alsoTry: ["On a tablet the page is called About tablet."],
    notes: [
      "Huawei: Developer options cannot be turned on in a second user, in PrivateSpace or while Digital Balance is on.",
      "If the Open About phone button does nothing, open Settings yourself.",
    ],
    sources: [
      "https://consumer.huawei.com/en/support/content/en-us00407281",
      "https://www.honor.com/uk/blog/how-to-use-android-developer-options/",
    ],
  ),
  OemGuide(
    id: "lenovo",
    name: "Lenovo tablet",
    unlock: [Tap("Settings"), Tap("About tablet"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["On some newer tablets Build number is inside About tablet > Software information."],
    fromMaker: false,
    sources: [
      "https://support.lenovo.com/us/en/solutions/ht504377-how-to-enable-the-hidden-developer-options-and-usb-debugging-lenovo-tab4-10-plus-lenovo-tb-x704v"
    ],
  ),
  OemGuide(
    id: "kyocera",
    name: "Kyocera",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    ja: _jaStock,
    fromMaker: false,
    sources: ["https://www.au.com/online-manual/kyt34/kyt34_01/m_10_00_15.html", "https://www.ymobile.jp/app/manual/503kc/sp/11-25.html"],
  ),
  OemGuide(
    id: "fcnt",
    name: "arrows (FCNT)",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    ja: _jaStock,
    fromMaker: false,
    sources: ["https://www.au.com/online-manual/arrows_we2/arrows_we2_01/m_10_00_17.html"],
  ),
  OemGuide(
    id: "nothing",
    name: "Nothing / CMF",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Nothing OS"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["Older Nothing OS: Settings > About phone > Software info > Build number."],
    sources: ["https://support.nothing.tech/hc/en-us/articles/22753992576913-How-do-I-enable-USB-debugging"],
  ),
  OemGuide(
    id: "transsion",
    name: "Tecno / Infinix / itel",
    unlock: [Tap("Settings"), Tap("My Phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    alsoTry: ["Other models: Settings > System > About device > Build number."],
    fromMaker: false,
    sources: ["https://www.carlcare.com/global/tips-detail/how-to-enable-or-disable-developer-options-android/"],
  ),
  OemGuide(
    id: "hmd",
    name: "Nokia / HMD",
    unlock: [Tap("Settings"), Tap("About phone"), Tap("Build number", 7)],
    devopts: [Tap("Settings"), Tap("System"), Tap("Developer options")],
    fromMaker: false,
    sources: ["https://developer.android.com/studio/debug/dev-options"],
  ),
  genericGuide,
];

/// Build facts as device_info reports them.
class DeviceFacts {
  final String manufacturer, brand, model, release;
  final int sdk;
  final Map<String, String> props;
  const DeviceFacts({this.manufacturer = "", this.brand = "", this.model = "", this.release = "", this.sdk = 0, this.props = const {}});

  static DeviceFacts fromMap(Object? m) {
    if (m is! Map) {
      return const DeviceFacts();
    }
    String s(Object? v) => v is String ? v : "";
    final p = m["props"];
    return DeviceFacts(
      manufacturer: s(m["manufacturer"]),
      brand: s(m["brand"]),
      model: s(m["model"]),
      release: s(m["release"]),
      sdk: m["sdk"] is int ? m["sdk"] as int : 0,
      props: p is Map
          ? {
              for (final e in p.entries)
                if (e.key is String && e.value is String) e.key as String: e.value as String
            }
          : const {},
    );
  }

  /// "Samsung SM-S921B", no repeated maker name.
  String get displayName {
    final mk = manufacturer.isEmpty ? brand : manufacturer;
    // makers that write their name in lower case keep it; "samsung" is shown "Samsung"
    const keep = {"vivo", "iQOO", "realme", "itel"};
    final m = mk.isEmpty ? "" : (keep.contains(mk) ? mk : mk[0].toUpperCase() + mk.substring(1));
    if (model.toLowerCase().startsWith(mk.toLowerCase()) || m.isEmpty) {
      return model;
    }
    return "$m $model".trim();
  }
}

OemGuide guideById(String id) => oemGuides.firstWhere((g) => g.id == id, orElse: () => genericGuide);

/// The family for this phone, or the generic guide.
OemGuide detectGuide(DeviceFacts f) => guideById(detectFamilyId(f));

/// Build.MANUFACTURER / BRAND first, then the skin's own property.
String detectFamilyId(DeviceFacts f) {
  final mk = f.manufacturer.toLowerCase().trim();
  final br = f.brand.toLowerCase().trim();
  bool any(List<String> xs) => xs.contains(mk) || xs.contains(br);
  bool has(String prop) => (f.props[prop] ?? "").isNotEmpty;
  if (any(["samsung"]) || has("ro.build.version.oneui")) {
    return "samsung";
  }
  if (any(["amazon"]) || (mk.isEmpty && f.model.startsWith("KF"))) {
    return "amazon";
  }
  if (any(["google"])) {
    return "google";
  }
  if (any(["xiaomi", "redmi", "poco"]) || has("ro.mi.os.version.name") || has("ro.miui.ui.version.name")) {
    // HyperOS has its own property; MIUI phones only the MIUI one
    return has("ro.miui.ui.version.name") && !has("ro.mi.os.version.name") ? "xiaomi_miui" : "xiaomi";
  }
  if (any(["oppo", "realme", "oneplus"]) ||
      has("ro.build.version.oplusrom") ||
      has("ro.build.version.opporom") ||
      has("ro.build.version.realmeui")) {
    return "oppo";
  }
  if (any(["iqoo"])) {
    return "iqoo"; // before vivo: iQOO phones report MANUFACTURER "vivo"
  }
  if (any(["vivo"]) || has("ro.vivo.os.build.display.id")) {
    return "vivo";
  }
  if (any(["motorola", "moto"])) {
    return "motorola";
  }
  if (any(["sony"])) {
    return "sony";
  }
  if (any(["sharp"])) {
    return "sharp";
  }
  if (any(["huawei", "honor"]) || has("ro.build.version.emui") || has("ro.build.version.magic")) {
    return "honor_huawei";
  }
  if (any(["lenovo"]) || has("ro.com.zui.version")) {
    return "lenovo";
  }
  if (any(["kyocera"])) {
    return "kyocera";
  }
  if (any(["fcnt", "fujitsu", "arrows"])) {
    return "fcnt";
  }
  if (any(["nothing", "cmf"])) {
    return "nothing";
  }
  if (["tecno", "infinix", "itel"].any((x) => mk.startsWith(x) || br.startsWith(x))) {
    return "transsion";
  }
  if (any(["hmd global", "nokia", "hmd"])) {
    return "hmd";
  }
  return "generic";
}

/// A web search for this phone's steps (only opened when the person taps it).
String searchUrl(DeviceFacts f) {
  final q = "${f.displayName} Android ${f.release} enable developer options select mock location app".trim();
  return Uri.https("www.google.com", "/search", {"q": q}).toString();
}
