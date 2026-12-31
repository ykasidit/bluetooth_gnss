package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the screen says when its page cannot be shown (the phone's WebView is too old, missing, or keeps stopping), and
 * where its button goes (pure; MainActivity draws it). In more languages than the app has: a person who meets this
 * sees nothing else of the app. Checked in test_webview_help.
 */
public final class webview_help {
    private webview_help() {
    }

    /** The oldest Chromium the page runs on (docs/web_pages.md). */
    public static final int MIN_VERSION = 83;

    static final String GOOGLE_WEBVIEW = "com.google.android.webview";
    static final String CHROME = "com.android.chrome";
    static final String WEBVIEW_NAME = "Android System WebView"; // its name in the Play Store, in every language

    private static final Pattern CHROMIUM = Pattern.compile("Chrome/(\\d{1,4})\\.");

    /** Chromium's major version from the WebView's user agent, 0 when it names none. Not the package's version: a
     *  maker's own package counts otherwise (Huawei's 14.0 is Chromium 99). */
    public static int chromium_of(@Nullable String user_agent) {
        final Matcher m = CHROMIUM.matcher(user_agent == null ? "" : user_agent);
        final String v = m.find() ? m.group(1) : null;
        return v == null ? 0 : Integer.parseInt(v);
    }

    /** The app to update in the Play Store, or "" when that is not the way: no Play Store that opens such a page, or a
     *  WebView that came with the system (AOSP, Huawei). Android 7 to 9 use Chrome itself; pkg is null when none works. */
    public static String store_package(@Nullable String pkg, boolean play, int sdk) {
        if (!play)
            return "";
        if (pkg == null)
            return sdk < 29 ? CHROME : GOOGLE_WEBVIEW;
        return pkg.startsWith(GOOGLE_WEBVIEW) || pkg.equals(CHROME) || pkg.startsWith("com.chrome.") ? pkg : "";
    }

    /** The words' language: the person's own choice, else the first of the phone's languages there are words for. */
    public static String lang_of(String choice, String phone_tags) {
        if (COLUMN.containsKey(choice))
            return choice;
        for (final String tag : phone_tags.split(",", -1)) {
            final String app = ui_text.lang_of_tag(tag); // English, Japanese and the three Chinese by the app's own rule
            if (!app.isEmpty())
                return app;
            final String l = tag.split("[-_]", 2)[0].toLowerCase(Locale.ROOT);
            final String known = "in".equals(l) ? "id" : l; // Java's old code for Indonesian
            if (COLUMN.containsKey(known))
                return known;
        }
        return ui_text.EN;
    }

    /** The message, one paragraph an element; none for NO_WEB_NONE. store: store_package's answer. */
    public static List<String> lines(String lang, int why, int chromium, String store) {
        final java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (why == web_logic.NO_WEB_OLD) {
            out.add(word(lang, OLD));
            if (chromium > 0 && chromium < MIN_VERSION)
                out.add(word(lang, VERSION).replace("{v}", String.valueOf(chromium)).replace("{min}", String.valueOf(MIN_VERSION)));
        } else if (why == web_logic.NO_WEB_MISSING) {
            out.add(word(lang, MISSING));
        } else if (why == web_logic.NO_WEB_RENDERER) {
            out.add(word(lang, RENDERER));
        } else {
            return List.of();
        }
        if (store.isEmpty()) {
            out.add(word(lang, SYSTEM));
            if (why == web_logic.NO_WEB_OLD)
                out.add(word(lang, NO_WAY));
        } else {
            out.add(word(lang, PLAY).replace("{app}", store.equals(CHROME) || store.startsWith("com.chrome.") ? "Google Chrome" : WEBVIEW_NAME));
        }
        return List.copyOf(out);
    }

    /** What a screenshot must tell us, always in English under the message: what failed, the WebView, the phone, the app,
     *  and the usual way to update. pkg / version: the WebView package's own ("" for none); why_text: one line. */
    public static String technical(int why, String why_text, int chromium, String pkg, String version, String store,
            String android, String phone, String abi, String app_version) {
        final String kind = why == web_logic.NO_WEB_OLD ? "WebView too old" : why == web_logic.NO_WEB_MISSING ? "no WebView could be made"
                : "WebView renderer stopped";
        return "Technical details: Bluetooth GNSS " + app_version + "\n"
                + kind + (why_text.isEmpty() ? "" : " - " + why_text) + "\n"
                + "WebView: " + (pkg.isEmpty() ? "none" : pkg + " " + version) + "\n"
                + "Chromium: " + (chromium > 0 ? String.valueOf(chromium) : "unknown") + ", needed: " + MIN_VERSION + "+\n"
                + "Android " + android + ", " + phone + ", " + abi + "\n"
                + (store.isEmpty() ? "To update: Settings > System > System update" : "To update: Play Store > " + store);
    }

    public static String update_label(String lang, String store) {
        return word(lang, store.isEmpty() ? BTN_SYSTEM : BTN_PLAY);
    }

    public static String retry_label(String lang) {
        return word(lang, BTN_RETRY);
    }

    public static String report_label(String lang) {
        return word(lang, BTN_REPORT);
    }

    public static String report_note(String lang) {
        return word(lang, REPORT);
    }

    static final String ISSUES = "https://github.com/ykasidit/bluetooth_gnss/issues";

    /** A new GitHub issue with the technical lines (owner, 2026-12-31: issues only, others can help there too). enc:
     *  percent-encoding (android.net.Uri.encode). The person sees it and submits it, or not. */
    public static String report_uri(String technical, java.util.function.UnaryOperator<String> enc) {
        return ISSUES + "/new?title=" + enc.apply("Bluetooth GNSS: the screen does not open (WebView)")
                + "&body=" + enc.apply("```\n" + technical + "\n```");
    }

    private static String word(String lang, String[] row) {
        final Integer c = COLUMN.get(lang);
        return row[c == null ? 0 : c];
    }

    static final Map<String, Integer> COLUMN = Map.ofEntries(Map.entry(ui_text.EN, 0), Map.entry("es", 1),
            Map.entry("pt", 2), Map.entry("fr", 3), Map.entry("de", 4), Map.entry("it", 5), Map.entry("ru", 6),
            Map.entry("id", 7), Map.entry("th", 8), Map.entry(ui_text.JA, 9), Map.entry(ui_text.CN, 10),
            Map.entry(ui_text.TW, 11), Map.entry(ui_text.HK, 12));

    // en, es, pt, fr, de, it, ru, id, th, ja, zh-CN, zh-TW, zh-HK
    static final String[] OLD = {
        "The app cannot open its screen: Android System WebView on this phone is too old.",
        "La aplicación no puede abrir su pantalla: Android System WebView es demasiado antiguo en este teléfono.",
        "O app não consegue abrir a tela: o Android System WebView deste telefone é antigo demais.",
        "L'application ne peut pas ouvrir son écran : Android System WebView est trop ancien sur ce téléphone.",
        "Die App kann ihren Bildschirm nicht öffnen: Android System WebView ist auf diesem Telefon zu alt.",
        "L'app non può aprire la sua schermata: Android System WebView su questo telefono è troppo vecchio.",
        "Приложение не может открыть свой экран: Android System WebView на этом телефоне слишком старый.",
        "Aplikasi tidak dapat membuka layarnya: Android System WebView di ponsel ini terlalu lama.",
        "แอปเปิดหน้าจอไม่ได้ เพราะ Android System WebView ในโทรศัพท์เครื่องนี้เก่าเกินไป",
        "アプリの画面を開けません。このスマートフォンの Android System WebView が古すぎます。",
        "应用无法打开界面：此手机上的 Android System WebView 版本过旧。",
        "應用程式無法開啟畫面：這支手機上的 Android System WebView 版本過舊。",
        "應用程式無法開啟畫面：這部手機上的 Android System WebView 版本過舊。"};
    static final String[] VERSION = {
        "This phone has version {v}. The app needs version {min} or newer.",
        "Este teléfono tiene la versión {v}. La aplicación necesita la versión {min} o una más reciente.",
        "Este telefone tem a versão {v}. O app precisa da versão {min} ou mais recente.",
        "Ce téléphone a la version {v}. L'application a besoin de la version {min} ou plus récente.",
        "Dieses Telefon hat Version {v}. Die App braucht Version {min} oder neuer.",
        "Questo telefono ha la versione {v}. L'app richiede la versione {min} o successiva.",
        "На этом телефоне версия {v}. Приложению нужна версия {min} или новее.",
        "Ponsel ini memiliki versi {v}. Aplikasi memerlukan versi {min} atau yang lebih baru.",
        "โทรศัพท์เครื่องนี้มีเวอร์ชัน {v} แอปต้องใช้เวอร์ชัน {min} ขึ้นไป",
        "このスマートフォンのバージョンは {v} です。アプリにはバージョン {min} 以降が必要です。",
        "此手机的版本为 {v}，应用需要 {min} 或更高版本。",
        "這支手機的版本是 {v}，應用程式需要 {min} 以上版本。",
        "這部手機的版本是 {v}，應用程式需要 {min} 或以上版本。"};
    static final String[] MISSING = {
        "The app cannot open its screen: Android System WebView is missing, turned off or being updated.",
        "La aplicación no puede abrir su pantalla: Android System WebView falta, está desactivado o se está actualizando.",
        "O app não consegue abrir a tela: o Android System WebView está ausente, desativado ou sendo atualizado.",
        "L'application ne peut pas ouvrir son écran : Android System WebView est absent, désactivé ou en cours de mise à jour.",
        "Die App kann ihren Bildschirm nicht öffnen: Android System WebView fehlt, ist deaktiviert oder wird gerade aktualisiert.",
        "L'app non può aprire la sua schermata: Android System WebView manca, è disattivato o è in fase di aggiornamento.",
        "Приложение не может открыть свой экран: Android System WebView отсутствует, отключён или обновляется.",
        "Aplikasi tidak dapat membuka layarnya: Android System WebView tidak ada, dinonaktifkan, atau sedang diperbarui.",
        "แอปเปิดหน้าจอไม่ได้ เพราะไม่มี Android System WebView หรือถูกปิดใช้งาน หรือกำลังอัปเดตอยู่",
        "アプリの画面を開けません。Android System WebView がないか、無効になっているか、更新中です。",
        "应用无法打开界面：Android System WebView 缺失、已停用或正在更新。",
        "應用程式無法開啟畫面：Android System WebView 不存在、已停用或正在更新。",
        "應用程式無法開啟畫面：Android System WebView 不存在、已停用或正在更新。"};
    static final String[] RENDERER = {
        "The app's screen stopped several times in a minute. Tap Try again. If it keeps stopping, an update of Android System WebView may help.",
        "La pantalla de la aplicación se detuvo varias veces en un minuto. Toca Reintentar. Si sigue pasando, actualizar Android System WebView puede ayudar.",
        "A tela do app parou várias vezes em um minuto. Toque em Tentar de novo. Se continuar, atualizar o Android System WebView pode ajudar.",
        "L'écran de l'application s'est arrêté plusieurs fois en une minute. Touchez Réessayer. Si cela continue, mettre à jour Android System WebView peut aider.",
        "Der Bildschirm der App wurde in einer Minute mehrmals beendet. Tippe auf Erneut versuchen. Passiert es weiter, kann ein Update von Android System WebView helfen.",
        "La schermata dell'app si è fermata più volte in un minuto. Tocca Riprova. Se continua, aggiornare Android System WebView può aiutare.",
        "Экран приложения несколько раз остановился за минуту. Нажмите «Повторить». Если это продолжается, может помочь обновление Android System WebView.",
        "Layar aplikasi berhenti beberapa kali dalam satu menit. Ketuk Coba lagi. Jika terus terjadi, memperbarui Android System WebView mungkin membantu.",
        "หน้าจอของแอปหยุดทำงานหลายครั้งในหนึ่งนาที แตะ ลองอีกครั้ง หากยังหยุดอยู่ การอัปเดต Android System WebView อาจช่วยได้",
        "アプリの画面が 1 分間に何度も停止しました。「もう一度試す」をタップしてください。停止が続く場合は、Android System WebView の更新で直ることがあります。",
        "应用界面在一分钟内多次停止。请点按“重试”。如果仍不断停止，更新 Android System WebView 可能会有帮助。",
        "應用程式畫面在一分鐘內多次停止。請輕觸「重試」。如果仍不斷停止，更新 Android System WebView 可能有幫助。",
        "應用程式畫面在一分鐘內多次停止。請輕按「重試」。如果仍不斷停止，更新 Android System WebView 可能有幫助。"};
    static final String[] PLAY = {
        "Tap Update to open {app} in the Play Store, and update it there (or turn it on). Then come back to this app.",
        "Toca Actualizar para abrir {app} en Play Store y actualízalo allí (o actívalo). Después vuelve a esta aplicación.",
        "Toque em Atualizar para abrir {app} na Play Store e atualize por lá (ou ative). Depois volte a este app.",
        "Touchez Mettre à jour pour ouvrir {app} dans le Play Store, puis mettez-le à jour (ou activez-le). Revenez ensuite dans cette application.",
        "Tippe auf Aktualisieren, um {app} im Play Store zu öffnen, und aktualisiere (oder aktiviere) es dort. Komm dann zu dieser App zurück.",
        "Tocca Aggiorna per aprire {app} nel Play Store e aggiornalo lì (o attivalo). Poi torna a questa app.",
        "Нажмите «Обновить», чтобы открыть {app} в Play Маркете, и обновите (или включите) его там. Затем вернитесь в это приложение.",
        "Ketuk Perbarui untuk membuka {app} di Play Store, lalu perbarui (atau aktifkan) di sana. Setelah itu kembali ke aplikasi ini.",
        "แตะ อัปเดต เพื่อเปิด {app} ใน Play Store แล้วอัปเดต (หรือเปิดใช้งาน) ที่นั่น จากนั้นกลับมาที่แอปนี้",
        "「更新」をタップすると Play ストアで {app} が開きます。そこで更新 (または有効化) してから、このアプリに戻ってください。",
        "点按“更新”在 Play 商店中打开 {app}，在那里更新（或启用），然后返回此应用。",
        "輕觸「更新」在 Play 商店開啟 {app}，在那裡更新（或啟用），然後返回這個應用程式。",
        "輕按「更新」在 Play 商店開啟 {app}，在那裡更新（或啟用），然後返回這個應用程式。"};
    static final String[] SYSTEM = {
        "On this phone it is normally updated together with the phone's own software. Tap Phone settings, look for a system update and install it. Then come back to this app.",
        "En este teléfono normalmente se actualiza junto con el software del propio teléfono. Toca Ajustes del teléfono, busca una actualización del sistema e instálala. Después vuelve a esta aplicación.",
        "Neste telefone ele normalmente é atualizado junto com o software do próprio telefone. Toque em Configurações do telefone, procure uma atualização do sistema e instale. Depois volte a este app.",
        "Sur ce téléphone, il est normalement mis à jour avec le logiciel du téléphone. Touchez Paramètres du téléphone, cherchez une mise à jour du système et installez-la. Revenez ensuite dans cette application.",
        "Auf diesem Telefon wird es normalerweise mit der Software des Telefons aktualisiert. Tippe auf Telefoneinstellungen, suche ein Systemupdate und installiere es. Komm dann zu dieser App zurück.",
        "Su questo telefono di solito si aggiorna insieme al software del telefono. Tocca Impostazioni del telefono, cerca un aggiornamento di sistema e installalo. Poi torna a questa app.",
        "На этом телефоне он обычно обновляется вместе с системой телефона. Нажмите «Настройки телефона», найдите обновление системы и установите его. Затем вернитесь в это приложение.",
        "Di ponsel ini biasanya diperbarui bersama perangkat lunak ponsel. Ketuk Setelan ponsel, cari pembaruan sistem, lalu pasang. Setelah itu kembali ke aplikasi ini.",
        "ในโทรศัพท์เครื่องนี้ ปกติจะอัปเดตพร้อมกับระบบของโทรศัพท์ แตะ การตั้งค่าโทรศัพท์ หาการอัปเดตระบบแล้วติดตั้ง จากนั้นกลับมาที่แอปนี้",
        "このスマートフォンでは、通常は本体のシステム更新と一緒に更新されます。「スマートフォンの設定」をタップし、システム アップデートを探してインストールしてから、このアプリに戻ってください。",
        "在此手机上，它通常随手机系统一起更新。点按“手机设置”，查找系统更新并安装，然后返回此应用。",
        "在這支手機上，它通常隨手機系統一起更新。輕觸「手機設定」，尋找系統更新並安裝，然後返回這個應用程式。",
        "在這部手機上，它通常隨手機系統一起更新。輕按「手機設定」，尋找系統更新並安裝，然後返回這個應用程式。"};
    static final String[] NO_WAY = {
        "If the phone has no newer update, this app cannot show its screen on it.",
        "Si no hay una actualización más reciente para el teléfono, esta aplicación no puede mostrar su pantalla en él.",
        "Se não houver atualização mais recente para o telefone, este app não consegue mostrar a tela nele.",
        "S'il n'existe pas de mise à jour plus récente pour ce téléphone, l'application ne peut pas y afficher son écran.",
        "Gibt es kein neueres Update für das Telefon, kann diese App ihren Bildschirm darauf nicht anzeigen.",
        "Se per il telefono non c'è un aggiornamento più recente, questa app non può mostrarvi la sua schermata.",
        "Если более нового обновления для телефона нет, приложение не сможет показать на нём свой экран.",
        "Jika tidak ada pembaruan yang lebih baru untuk ponsel ini, aplikasi ini tidak dapat menampilkan layarnya.",
        "หากโทรศัพท์ไม่มีอัปเดตที่ใหม่กว่านี้ แอปนี้จะแสดงหน้าจอบนเครื่องนี้ไม่ได้",
        "これより新しいアップデートがない場合、このスマートフォンではアプリの画面を表示できません。",
        "如果手机没有更新的系统版本，此应用将无法在该手机上显示界面。",
        "如果手機沒有更新的系統版本，這個應用程式就無法在上面顯示畫面。",
        "如果手機沒有更新的系統版本，這個應用程式就無法在上面顯示畫面。"};
    static final String[] BTN_PLAY = {"Update", "Actualizar", "Atualizar", "Mettre à jour", "Aktualisieren", "Aggiorna", "Обновить",
        "Perbarui", "อัปเดต", "更新", "更新", "更新", "更新"};
    static final String[] BTN_SYSTEM = {"Phone settings", "Ajustes del teléfono", "Configurações do telefone", "Paramètres du téléphone",
        "Telefoneinstellungen", "Impostazioni del telefono", "Настройки телефона", "Setelan ponsel", "การตั้งค่าโทรศัพท์",
        "スマートフォンの設定", "手机设置", "手機設定", "手機設定"};
    static final String[] BTN_RETRY = {"Try again", "Reintentar", "Tentar de novo", "Réessayer", "Erneut versuchen", "Riprova", "Повторить",
        "Coba lagi", "ลองอีกครั้ง", "もう一度試す", "重试", "重試", "重試"};
    static final String[] BTN_REPORT = {"Report", "Informar", "Relatar", "Signaler", "Melden", "Segnala", "Сообщить", "Laporkan",
        "รายงาน", "報告する", "报告", "回報", "報告"};
    static final String[] REPORT = {
        "Still not working? Tap Report to open a GitHub issue with the details below, so that the developer and others can help. It is public and needs a GitHub account; you submit it yourself.",
        "¿Sigue sin funcionar? Toca Informar para abrir un issue de GitHub con los datos de abajo; así el desarrollador y otras personas pueden ayudar. Es público y necesita una cuenta de GitHub; lo envías tú.",
        "Ainda não funciona? Toque em Relatar para abrir uma issue no GitHub com os dados abaixo; assim o desenvolvedor e outras pessoas podem ajudar. É pública e requer uma conta do GitHub; quem envia é você.",
        "Cela ne fonctionne toujours pas ? Touchez Signaler pour ouvrir une issue GitHub avec les détails ci-dessous : le développeur et d'autres personnes pourront aider. Elle est publique et demande un compte GitHub ; c'est vous qui l'envoyez.",
        "Funktioniert es weiterhin nicht? Tippe auf Melden, um ein GitHub-Issue mit den Angaben unten zu öffnen; so können der Entwickler und andere helfen. Es ist öffentlich und braucht ein GitHub-Konto; abschicken musst du es selbst.",
        "Non funziona ancora? Tocca Segnala per aprire una issue su GitHub con i dettagli qui sotto: lo sviluppatore e altre persone potranno aiutare. È pubblica e richiede un account GitHub; la invii tu.",
        "Всё ещё не работает? Нажмите «Сообщить», чтобы открыть issue на GitHub со сведениями ниже: помочь смогут разработчик и другие люди. Оно публичное, нужен аккаунт GitHub; отправляете его вы сами.",
        "Masih belum berfungsi? Ketuk Laporkan untuk membuka issue GitHub dengan detail di bawah ini, agar pengembang dan orang lain dapat membantu. Isinya publik dan perlu akun GitHub; Anda sendiri yang mengirimnya.",
        "ยังใช้งานไม่ได้ใช่ไหม แตะ รายงาน เพื่อเปิด GitHub issue พร้อมรายละเอียดด้านล่าง ผู้พัฒนาและคนอื่นจะได้ช่วยกันได้ เนื้อหาเป็นสาธารณะและต้องมีบัญชี GitHub โดยคุณเป็นผู้กดส่งเอง",
        "それでも動かない場合は、「報告する」をタップすると、下の詳細が入った GitHub issue が開き、開発者やほかの人が助けることができます。公開され、GitHub アカウントが必要です。送信はご自身で行います。",
        "仍然无法使用？点按“报告”，创建包含下方详细信息的 GitHub issue，开发者和其他人都可以提供帮助。内容是公开的，需要 GitHub 账号，由您自己提交。",
        "仍然無法使用？輕觸「回報」，建立包含下方詳細資料的 GitHub issue，開發人員和其他人都可以提供協助。內容是公開的，需要 GitHub 帳號，由您自己送出。",
        "仍然無法使用？輕按「報告」，建立包含下方詳細資料的 GitHub issue，開發人員和其他人都可以提供協助。內容是公開的，需要 GitHub 帳戶，由您自己提交。"};
}
