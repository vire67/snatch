# Snatch — اخطف مقطعك

**Snatch** بمعنى خطف المقطع بسرعة: تطبيق سطح مكتب (Windows + Linux) لخطف مقاطع
TikTok وInstagram وX وYouTube بأعلى جودة وبدون علامة مائية، مع حذف الموسيقى
على جهازك. نفس منطق ومصادر وحدود تطبيق أندرويد «محمّل المقاطع».

الشعار: **اخطف مقطعك بأعلى جودة وبدون علامة مائية**

## التشغيل

- **Windows:** فك ضغط `Snatch-0.0.1-windows-x64.zip` وشغّل `Snatch/Snatch.exe`.
  نسخة محمولة، بدون تثبيت. (قد يعرض Windows SmartScreen تحذيرًا لأن التطبيق
  غير موقّع رقميًا بعد: «مزيد من المعلومات» ثم «تشغيل على أي حال».)
- **Linux:** فك ضغط `Snatch-0.0.1-linux-x64.tar.gz` وشغّل `Snatch/Snatch`.

لا تحتاج تثبيت أي أدوات: ffmpeg مضمّن داخل الحزمة لكل منصة.

## المميزات

- لصق رابط مع كشف منصة تلقائي، وسحب وإفلات روابط وملفات في النافذة.
- جلب وعرض الصورة والعنوان والمدة والجودات الحقيقية بأحجامها.
  - TikTok: نسخة HD نظيفة بدون علامة مائية (tikwm).
  - X: نسخ mp4 الأصلية (syndication ثم fxTwitter ثم vxTwitter) + اكتشاف
    HLS لنسخ أعلى من سلم mp4 متى وُجدت (مثل 1080p)، مع توضيح حد X.
  - YouTube: جودات حتى 2160p (InnerTube VISIONOS + visitorData)،
    ودمج الصوت والفيديو على جهازك بـ ffmpeg بدون إعادة ضغط.
  - Instagram: بيانات oEmbed + خوادم Cobalt المجتمعية.
- تحميل أعلى جودة افتراضيًا (أو سقف جودة من الإعدادات)، وخيار الصوت فقط.
- مجلد حفظ يختاره المستخدم ويُحفظ، سجل وإعدادات محلية، تقدم تحميل وإلغاء،
  رسائل خطأ عربية صادقة، فتح الملف/إظهار في المجلد/نسخ المسار.
- **حذف الموسيقى على الجهاز**: زر «🎬 فيديو بدون موسيقى» (الناتج مقطع فيديو
  بصوت نظيف) و«صوت فقط بدون موسيقى» و«موسيقى فقط». نموذج
  UVR-MDX-NET Voc FT (66.8 MB) يُنزّل مرة واحدة مع تحقق SHA-256،
  والمعالجة كاملة على جهازك (ONNX Runtime + STFT منقولة من نسخة أندرويد)
  بدون رفع أي ملف. الصدى والريفيرب والكورال قد يبقى منها أثر بسيط.
- **تحديث ذاتي من داخل التطبيق**: يفحص عند التشغيل (قابل للإيقاف في
  الإعدادات) أو بزر «فحص التحديثات»، ويعرض رقم الإصدار الجديد وملاحظاته
  وحجمه، ثم ينزّل ويتحقق من البصمة ويستبدل ملفاته ويعيد تشغيل نفسه —
  بدون تنزيل يدوي من GitHub. إعداداتك وسجلك محفوظة خارج مجلد التطبيق
  فلا تضيع مع التحديث.

المحتوى الخاص أو المحذوف أو المدفوع ما يتحمّل. خوادم Cobalt المجتمعية
لإنستغرام قد تتعطل أحيانًا.

## التحديث الذاتي (للمطوّر)

- المصدر خلف الكواليس: إصدارات GitHub للمستودع العام `vire67/snatch`:
  `GET https://api.github.com/repos/vire67/snatch/releases/latest`
- مقارنة semver بين `tag_name` (مثل `v0.0.1`) ونسخة التطبيق.
- اختيار أصل المنصة بنمط ثابت يعمل للإصدارات القادمة:
  `Snatch-*-windows*.zip` و`Snatch-*-linux*.tar.gz`
  (أسماء إصدار 0.0.1: `Snatch-0.0.1-windows-x64.zip`،
  `Snatch-0.0.1-linux-x64.tar.gz`، وأندرويد `Snatch-0.0.1-android.apk`).
- التحقق من البصمة: حقل `digest` (`sha256:...`) في أصل GitHub API،
  أو ملف `SHA256SUMS.txt` المرفق بالإصدار إن وجد؛ عدم التطابق يوقف التحديث.
- التثبيت: فك الضغط في مجلد مؤقت، ثم سكربت مساعد صغير
  (Windows: `.bat` بـ robocopy، Linux: `sh`) ينتظر إغلاق التطبيق ويستبدل
  ملفات مجلد التطبيق المحمول ويعيد تشغيله. إن كان المجلد غير قابل للكتابة
  تظهر رسالة عربية واضحة ويُفتح مجلد التنزيل بدل الفشل الصامت.
- الإعدادات والسجل في `userData` خارج مجلد الاستبدال.

## البناء من المصدر

التقنية: Electron 33 (واجهة ويب عربية RTL، هوية داكنة/ذهبية:
`#0E0F13` / `#16181F` / `#C9A86A`) بتجميع يدوي خفيف بدل electron-builder،
ليُبنى Windows+Linux متقاطعًا من Linux بذاكرة محدودة.
ffmpeg مضمّن لكل منصة من إصدارات eugeneware/ffmpeg-static ‏(b6.1.1،
نحو 80 MB قبل الضغط لكل منصة)، وonnxruntime-node 1.19.2 مقلّمًا لمنصة
كل حزمة فقط.

```bash
cd video-downloader-desktop
mkdir -p .cache && cd .cache
# Electron الرسمي + التحقق من البصمات
curl -LO https://github.com/electron/electron/releases/download/v33.2.1/electron-v33.2.1-win32-x64.zip
curl -LO https://github.com/electron/electron/releases/download/v33.2.1/electron-v33.2.1-linux-x64.zip
curl -LO https://github.com/electron/electron/releases/download/v33.2.1/SHASUMS256.txt
sha256sum -c <(grep -E 'electron-v33.2.1-(win32|linux)-x64.zip' SHASUMS256.txt)
# ffmpeg لكل منصة
curl -LO https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-win32-x64
curl -LO https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-linux-x64
# (اختياري) ختم أيقونة exe ويندوز عبر wine
curl -L -o rcedit-x64.exe https://github.com/electron/rcedit/releases/download/v2.0.0/rcedit-x64.exe
cd ..
npm install --omit=dev --ignore-scripts onnxruntime-node@1.19.2
node build.mjs            # الحزمتان + SHA256SUMS.txt في ~/workspace/your_files
# أو منصة واحدة: node build.mjs linux | node build.mjs win32
```

## الاختبار

```bash
node test/engine-test.js fetch     # جلب وتحميل حقيقي من يوتيوب
node test/engine-test.js separate  # حذف موسيقى بالنموذج الفعلي (ينزّله مرة واحدة)
node test/engine-test.js update    # منطق التحديث بمحاكاة إصدار GitHub + استبدال فعلي
node test/engine-test.js all
```

## البنية

- `src/engine.js` — منطق الجلب والتحميل (منقول بأمانة من `MainActivity.java`).
- `src/mdx.js` — FFT/STFT/دمج MDX (منقول من `MdxCore.java`) + ONNX Runtime.
- `src/separate.js` — خط حذف الموسيقى (منقول من `AudioEngine.java`، ffmpeg للفك/الترميز).
- `src/updater.js` — التحديث الذاتي من إصدارات GitHub.
- `src/main.js` / `src/preload.js` / `src/renderer/` — Electron والواجهة.
- `build.mjs` — تجميع الحزمتين.
