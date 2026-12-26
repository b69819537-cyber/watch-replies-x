# Watch Replies X

**Version 5.2.0 · phone app 5.2 · watch app 5 · نسخهٔ ۵.۲**

Read and reply to phone notifications from your CMF Watch Pro 2 — in ten languages:
فارسی · English · 简体中文 · Русский · Español · العربية · हिन्दी · Français · Deutsch · Türkçe

**Download:** [watch-replies-x-phone.apk](watch-replies-x-phone.apk) (Android 12+, 1.1 MB)

**Privacy warning:** Watch Replies X sends sender names, message text and your replies over the watch's Bluetooth app channel without encryption. Another Bluetooth device in range may be able to read them or send data to the app. Do not use it for sensitive or confidential conversations.

**هشدار حریم خصوصی:** Watch Replies X نام فرستنده، متن پیام‌ها و پاسخ‌هایت را بدون رمزنگاری از کانال بلوتوث برنامهٔ ساعت می‌فرستد. ممکن است دستگاه بلوتوثی دیگری در اطراف بتواند آن‌ها را بخواند یا داده‌ای به برنامه بفرستد. برای گفت‌وگوهای حساس یا محرمانه از آن استفاده نکن.

**New in 5.2:** the watch app remembers which message the keyboard was opened for (id and sender), so a message that arrives while you type can no longer take over the reply target or the "Reply to" header. The phone app now shows the privacy warning before you turn on notification access. Phone app 5.2 (versionCode 7); watch app 5 (store version 5.0.0). Replies typed on the watch are sent directly through the notification's own reply action (5.1); the clipboard is used only when the source app has no direct reply.

---

## English

Read WhatsApp, Telegram, SMS and other notifications on your **CMF Watch Pro 2** and answer them from the watch — with a quick reply or a typed reply.

1. **Phone:** copy `watch-replies-x-phone.apk` to your Android phone (Android 12 or newer) and open it. If Android asks, allow installing unknown apps.
2. Open **Watch Replies X** and allow Bluetooth / nearby devices.
3. **Watch (once):** install the patched firmware and the App Loader on the watch: https://fmc.tools/firmware (unofficial, at your own risk; skip if Watch Replies Pro or Watch Mirror already runs on the watch).
4. **Watch (app):** keep Nothing X connected and the watch on its home screen. In the phone app open **Update** and tap **“Update phone and watch”**. Wait until 100 %.
5. **Phone:** turn on **notification access** in the app, then tap **“Connect to watch”**.
6. **Watch:** open the app list → **Custom Apps** → **Watch Replies X**.
7. **Language:** in the phone app open the **Language** card and pick your language. Close and reopen the watch app with the crown if it was open.
8. **Test:** tap **“Send a test message to the watch”**. Answer with a quick reply or **Type reply**.

Messages travel only over the phone–watch Bluetooth link without encryption; nothing is uploaded. The watch app is a `no_std` Rust app for the CMF Watch Pro 2 with patched firmware and App Loader; the 5.0 app was tried on a real phone and watch by the author, and the 5.2 fixes are covered by host tests.

---

## فارسی

WhatsApp، Telegram، SMS و اعلان‌های برنامه‌های دیگر را روی **CMF Watch Pro 2** ببین و از روی ساعت جواب بده — با پاسخ سریع یا متن تایپ‌شده.

**تازه در ۵.۲:** اپ ساعت یادش می‌ماند کیبورد برای پاسخ به کدام پیام باز شده (شناسه و نام فرستنده)، پس اگر وسط تایپ پیام تازه‌ای برسد دیگر پاسخ به آن پیام نمی‌رود و سرصفحهٔ «پاسخ به …» هم عوض نمی‌شود. اپ گوشی هم پیش از روشن‌کردن دسترسی اعلان‌ها پنجرهٔ هشدار حریم خصوصی را نشان می‌دهد. اپ گوشی ۵.۲ (versionCode 7)؛ اپ ساعت ۵ (نسخهٔ فروشگاه 5.0.0). پاسخ تایپ‌شده مستقیم در همان اعلان فرستاده می‌شود (۵.۱)؛ کلیپ‌بورد فقط وقتی است که اپ مبدأ «پاسخ مستقیم» نداشته باشد.

۱. **گوشی:** فایل `watch-replies-x-phone.apk` را روی گوشی اندروید ۱۲ به بالا نصب کن. اگر پرسید، «نصب از منابع ناشناس» را اجازه بده.
۲. برنامهٔ **Watch Replies X** را باز کن و اجازهٔ بلوتوث (دستگاه‌های اطراف) را بده.
۳. **ساعت — یک‌بار:** فریمور پچ‌شده و App Loader را از https://fmc.tools/firmware روی ساعت نصب کن (غیررسمی، با مسئولیت خودت؛ اگر Watch Replies Pro یا Watch Mirror را داری، قبلاً انجام شده).
۴. **نصب اپ ساعت:** Nothing X باز باشد و ساعت به گوشی وصل باشد. در اپ گوشی، بخش **«به‌روزرسانی»**، دکمهٔ **«به‌روزرسانی گوشی و ساعت»** را بزن تا ۱۰۰٪ شود.
۵. **گوشی:** **«دسترسی اعلان‌ها را بده»** را روشن کن، بعد **«اتصال به ساعت»** را بزن.
۶. **ساعت:** لیست برنامه‌ها ← **Custom Apps** ← **Watch Replies X**.
۷. **زبان:** در اپ گوشی کارت **«زبان»** را باز کن و زبانت را انتخاب کن. اگر اپ ساعت باز بود، با تاج ببند و دوباره باز کن.
۸. **آزمایش:** دکمهٔ **«فرستادن پیام آزمایشی به ساعت»** را بزن و با یک پاسخ سریع یا متن تایپ‌شده جواب بده.

پیام‌ها فقط از راه بلوتوث و بدون رمزنگاری بین گوشی و ساعت جابه‌جا می‌شوند؛ چیزی جایی فرستاده نمی‌شود. اپ ساعت نسخهٔ ۵ روی گوشی و ساعت واقعی آزمایش شده و رفع ایرادهای ۵.۲ با تست‌های میزبان بررسی شده است.

---

## 简体中文

在 **CMF Watch Pro 2** 上查看 WhatsApp、Telegram、短信和其他应用的通知，并直接从手表回复——可用快捷回复或自己输入的文字。

1. **手机：** 把 `watch-replies-x-phone.apk` 复制到 Android 12 或更高版本的手机并打开。如果系统询问，请允许“安装未知应用”。
2. 打开 **Watch Replies X**，允许蓝牙 / 附近设备权限。
3. **手表（只需一次）：** 在手表上安装补丁固件和 App Loader：https://fmc.tools/firmware （非官方，风险自负；如果手表上已有 Watch Replies Pro 或 Watch Mirror，则已装好）。
4. **手表应用：** 保持 Nothing X 连接手表，并让手表停在主屏幕。在手机应用中打开 **更新**，点按 **“更新手机和手表”**，等到 100 %。
5. **手机：** 开启 **“授予通知使用权”**，然后点按 **“连接手表”**。
6. **手表：** 应用列表 → **Custom Apps** → **Watch Replies X**。
7. **语言：** 在手机应用打开 **“语言”** 卡片并选择语言。如果手表应用正开着，用表冠关闭后再打开。
8. **测试：** 点按 **“向手表发送测试消息”**，用快捷回复或自己输入的文字回答。

消息只在手机和手表之间的蓝牙连接中传输，不会上传到任何地方。手表应用尚未在真实手机和手表上测试。

---

## Русский

Смотрите уведомления WhatsApp, Telegram, SMS и других приложений на **CMF Watch Pro 2** и отвечайте прямо с часов — быстрым ответом или своим текстом.

1. **Телефон:** скопируйте `watch-replies-x-phone.apk` на телефон с Android 12 или новее и откройте файл. Если Android спросит, разрешите установку неизвестных приложений.
2. Откройте **Watch Replies X** и разрешите доступ к Bluetooth / устройствам поблизости.
3. **Часы (один раз):** установите на часы пропатченную прошивку и App Loader: https://fmc.tools/firmware (неофициально, на ваш риск; если на часах уже есть Watch Replies Pro или Watch Mirror, это уже сделано).
4. **Приложение на часах:** пусть Nothing X будет подключён к часам, а часы — на главном экране. В приложении телефона откройте **Обновление** и нажмите **«Обновить телефон и часы»**. Дождитесь 100 %.
5. **Телефон:** включите **«Дать доступ к уведомлениям»**, затем нажмите **«Подключить часы»**.
6. **Часы:** список приложений → **Custom Apps** → **Watch Replies X**.
7. **Язык:** в приложении телефона откройте карточку **«Язык»** и выберите язык. Если приложение на часах открыто, закройте его коронкой и откройте снова.
8. **Проверка:** нажмите **«Отправить тестовое сообщение на часы»** и ответьте быстрым ответом или своим текстом.

Сообщения идут только по Bluetooth между телефоном и часами; никуда не отправляются. Приложение для часов ещё не проверено на реальном телефоне и часах.

---

## Español

Lee las notificaciones de WhatsApp, Telegram, SMS y otras apps en tu **CMF Watch Pro 2** y respóndelas desde el reloj, con una respuesta rápida o escribiendo la tuya.

1. **Teléfono:** copia `watch-replies-x-phone.apk` a tu teléfono Android 12 o más nuevo y ábrelo. Si Android lo pide, permite instalar apps desconocidas.
2. Abre **Watch Replies X** y permite el acceso a Bluetooth / dispositivos cercanos.
3. **Reloj (una vez):** instala en el reloj el firmware parcheado y el App Loader: https://fmc.tools/firmware (no oficial, bajo tu responsabilidad; si ya tienes Watch Replies Pro o Watch Mirror, ya está hecho).
4. **App del reloj:** mantén Nothing X conectado y el reloj en su pantalla principal. En la app del teléfono abre **Actualización** y pulsa **«Actualizar teléfono y reloj»**. Espera hasta el 100 %.
5. **Teléfono:** activa **«Dar acceso a notificaciones»** y pulsa **«Conectar al reloj»**.
6. **Reloj:** lista de apps → **Custom Apps** → **Watch Replies X**.
7. **Idioma:** en la app del teléfono abre la tarjeta **«Idioma»** y elige tu idioma. Si la app del reloj estaba abierta, ciérrala con la corona y vuelve a abrirla.
8. **Prueba:** pulsa **«Enviar un mensaje de prueba al reloj»** y responde con una respuesta rápida o escribiendo.

Los mensajes solo viajan por Bluetooth entre el teléfono y el reloj; no se suben a ningún sitio. La app del reloj aún no se ha probado en un teléfono y un reloj reales.

---

## العربية

اقرأ إشعارات واتساب وتيليجرام والرسائل النصية والتطبيقات الأخرى على **CMF Watch Pro 2** وردّ من الساعة — برد سريع أو بنص تكتبه.

١. **الهاتف:** انسخ `watch-replies-x-phone.apk` إلى هاتف أندرويد ١٢ أو أحدث وافتحه. إذا سأل أندرويد، اسمح بتثبيت التطبيقات غير المعروفة.
٢. افتح **Watch Replies X** واسمح بالبلوتوث / الأجهزة القريبة.
٣. **الساعة (مرة واحدة):** ثبّت على الساعة البرنامج الثابت المعدّل وApp Loader: https://fmc.tools/firmware (غير رسمي، على مسؤوليتك؛ إذا كانت Watch Replies Pro أو Watch Mirror مثبتة على الساعة فقد فعلت هذا سابقًا).
٤. **تطبيق الساعة:** أبقِ Nothing X متصلًا بالساعة والساعة على شاشتها الرئيسية. في تطبيق الهاتف افتح **التحديث** واضغط **«تحديث الهاتف والساعة»** وانتظر حتى ١٠٠٪.
٥. **الهاتف:** شغّل **«امنح الوصول إلى الإشعارات»** ثم اضغط **«الاتصال بالساعة»**.
٦. **الساعة:** قائمة التطبيقات ← **Custom Apps** ← **Watch Replies X**.
٧. **اللغة:** في تطبيق الهاتف افتح بطاقة **«اللغة»** واختر لغتك. إذا كان تطبيق الساعة مفتوحًا فأغلقه بالتاج ثم افتحه مرة أخرى.
٨. **التجربة:** اضغط **«إرسال رسالة تجريبية إلى الساعة»** وردّ برد سريع أو بنص تكتبه.

الرسائل تمر فقط عبر البلوتوث بين الهاتف والساعة؛ لا يُرسل شيء إلى أي مكان. لم يُختبر تطبيق الساعة على هاتف وساعة حقيقيين بعد.

---

## हिन्दी

**CMF Watch Pro 2** पर WhatsApp, Telegram, SMS और दूसरे ऐप के नोटिफ़िकेशन देखें और घड़ी से ही जवाब दें — क्विक रिप्लाई से या खुद टाइप करके।

१. **फ़ोन:** `watch-replies-x-phone.apk` को Android 12 या नए फ़ोन में कॉपी करें और उसे खोलें। Android पूछे तो «अज्ञात ऐप इंस्टॉल करें» की अनुमति दें।
२. **Watch Replies X** खोलें और Bluetooth / आस-पास के डिवाइस की अनुमति दें।
३. **घड़ी (एक बार):** घड़ी पर पैच किया हुआ फ़र्मवेयर और App Loader इंस्टॉल करें: https://fmc.tools/firmware (अनौपचारिक, अपने जोखिम पर; अगर घड़ी पर Watch Replies Pro या Watch Mirror पहले से है तो यह हो चुका है)।
४. **घड़ी वाला ऐप:** Nothing X को घड़ी से कनेक्ट रखें और घड़ी को उसकी मुख्य स्क्रीन पर रखें। फ़ोन ऐप में **अपडेट** खोलें और **«फ़ोन और घड़ी अपडेट करें»** दबाएँ। १०० % तक इंतज़ार करें।
५. **फ़ोन:** **«नोटिफ़िकेशन एक्सेस दें»** चालू करें, फिर **«घड़ी से कनेक्ट करें»** दबाएँ।
६. **घड़ी:** ऐप सूची → **Custom Apps** → **Watch Replies X**।
७. **भाषा:** फ़ोन ऐप में **«भाषा»** कार्ड खोलें और अपनी भाषा चुनें। अगर घड़ी वाला ऐप खुला था तो उसे क्राउन से बंद करके फिर खोलें।
८. **जाँच:** **«घड़ी पर एक टेस्ट संदेश भेजें»** दबाएँ और क्विक रिप्लाई या टाइप करके जवाब दें।

संदेश सिर्फ़ फ़ोन और घड़ी के बीच Bluetooth से जाते हैं; कहीं अपलोड नहीं होते। घड़ी वाला ऐप असली फ़ोन और घड़ी पर अभी परखा नहीं गया है।

---

## Français

Lisez les notifications de WhatsApp, Telegram, SMS et d’autres apps sur votre **CMF Watch Pro 2** et répondez depuis la montre — avec une réponse rapide ou votre propre texte.

1. **Téléphone :** copiez `watch-replies-x-phone.apk` sur votre téléphone Android 12 ou plus récent et ouvrez-le. Si Android le demande, autorisez l’installation d’apps inconnues.
2. Ouvrez **Watch Replies X** et autorisez Bluetooth / les appareils à proximité.
3. **Montre (une fois) :** installez sur la montre le firmware modifié et l’App Loader : https://fmc.tools/firmware (non officiel, à vos risques ; si Watch Replies Pro ou Watch Mirror est déjà sur la montre, c’est déjà fait).
4. **App de la montre :** gardez Nothing X connecté à la montre et la montre sur son écran d’accueil. Dans l’app du téléphone, ouvrez **Mise à jour** et touchez **« Mettre à jour téléphone et montre »**. Attendez 100 %.
5. **Téléphone :** activez **« Donner l’accès aux notifications »**, puis touchez **« Connecter à la montre »**.
6. **Montre :** liste des apps → **Custom Apps** → **Watch Replies X**.
7. **Langue :** dans l’app du téléphone, ouvrez la carte **« Langue »** et choisissez votre langue. Si l’app de la montre était ouverte, fermez-la avec la couronne et rouvrez-la.
8. **Test :** touchez **« Envoyer un message test à la montre »** et répondez avec une réponse rapide ou en écrivant.

Les messages passent uniquement par Bluetooth entre le téléphone et la montre ; rien n’est envoyé ailleurs. L’app de la montre n’a pas encore été testée sur un vrai téléphone et une vraie montre.

---

## Deutsch

Lies Benachrichtigungen von WhatsApp, Telegram, SMS und anderen Apps auf deiner **CMF Watch Pro 2** und antworte von der Uhr aus — mit einer Schnellantwort oder eigenem Text.

1. **Telefon:** Kopiere `watch-replies-x-phone.apk` auf dein Android-Telefon (Android 12 oder neuer) und öffne die Datei. Wenn Android fragt, erlaube das Installieren unbekannter Apps.
2. Öffne **Watch Replies X** und erlaube Bluetooth / Geräte in der Nähe.
3. **Uhr (einmal):** Installiere auf der Uhr die gepatchte Firmware und den App Loader: https://fmc.tools/firmware (inoffiziell, auf eigenes Risiko; wenn Watch Replies Pro oder Watch Mirror schon läuft, ist das erledigt).
4. **Uhr-App:** Halte Nothing X verbunden und die Uhr auf ihrem Startbildschirm. Öffne in der Telefon-App **Aktualisierung** und tippe auf **„Telefon und Uhr aktualisieren“**. Warte bis 100 %.
5. **Telefon:** Schalte **„Benachrichtigungszugriff geben“** ein und tippe dann auf **„Mit Uhr verbinden“**.
6. **Uhr:** App-Liste → **Custom Apps** → **Watch Replies X**.
7. **Sprache:** Öffne in der Telefon-App die Karte **„Sprache“** und wähle deine Sprache. Wenn die Uhr-App offen war, schließe sie mit der Krone und öffne sie neu.
8. **Test:** Tippe auf **„Testnachricht an die Uhr senden“** und antworte mit einer Schnellantwort oder tippe selbst.

Nachrichten laufen nur über Bluetooth zwischen Telefon und Uhr; nichts wird hochgeladen. Die Uhr-App wurde noch nicht auf einem echten Telefon und einer echten Uhr getestet.

---

## Türkçe

**CMF Watch Pro 2** saatinde WhatsApp, Telegram, SMS ve diğer uygulamaların bildirimlerini gör ve saatten yanıtla — hazır yanıtla ya da kendin yazarak.

1. **Telefon:** `watch-replies-x-phone.apk` dosyasını Android 12 veya üstü telefonuna kopyala ve aç. Android sorarsa bilinmeyen uygulama yüklemeye izin ver.
2. **Watch Replies X** uygulamasını aç ve Bluetooth / yakındaki cihazlar iznini ver.
3. **Saat (bir kez):** Saate yamalı yazılımı ve App Loader’ı kur: https://fmc.tools/firmware (resmî değil, kendi sorumluluğunda; saatte Watch Replies Pro veya Watch Mirror varsa bu zaten yapıldı).
4. **Saat uygulaması:** Nothing X bağlı ve saat ana ekranında olsun. Telefon uygulamasında **Güncelleme** bölümünü aç ve **„Telefonu ve saati güncelle“** düğmesine bas. %100 olana kadar bekle.
5. **Telefon:** **„Bildirim erişimi ver“** seçeneğini aç, sonra **„Saate bağlan“** düğmesine bas.
6. **Saat:** uygulama listesi → **Custom Apps** → **Watch Replies X**.
7. **Dil:** telefon uygulamasında **„Dil“** kartını aç ve dilini seç. Saat uygulaması açıksa taçla kapatıp yeniden aç.
8. **Deneme:** **„Saate bir test mesajı gönder“** düğmesine bas ve hazır yanıtla ya da yazarak yanıtla.

Mesajlar yalnızca telefon ile saat arasındaki Bluetooth bağlantısından şifrelenmeden geçer; hiçbir yere yüklenmez. Saat uygulamasının 5.0 sürümü gerçek bir telefon ve saatte denendi; 5.2 düzeltmeleri host testleriyle doğrulandı.

---

## Source and license

- **Source:** this repository holds the watch app (`src/`), the phone app (`phone/src/`, Kotlin, no AndroidX), the build scripts (`tools/`), the browser preview (`preview/`) and the FMC store package (`store/apps/watch-replies-x/`).
- **License:** MIT — see [LICENSE](LICENSE). The Vazirmatn fonts in `fonts/` are under the SIL Open Font License 1.1.
- **Build:** `node tools/pack_app.mjs` builds the watch package (Rust, `thumbv7em-none-eabi`); `bash tools/build_phone_apk.sh` builds the phone APK (Kotlin + Android SDK 34, no Gradle); `bash tools/run_install_test.sh` runs the installer tests; for the watch host tests (Rust, `wasm32-wasip1`) use `tools/run_install_test.sh`'s README, `cargo test --target wasm32-wasip1`.
- **Privacy:** the watch app sends sender names, message text and replies over the watch's Bluetooth app channel without encryption; see the warning at the top of this file and in the store page.
