# v0.0.3 — إصلاح رابط X / X link fix

## بالعربية

- إصلاح عيب في أندرويد كان يرفض كل روابط X برسالة «ما لقيت رقم المنشور»
  رغم صحة الرابط، بسبب فحص نتيجة البحث في الرابط مرتين. الجلب يعمل الآن
  بصيغ الروابط المعتادة (مع معاملات المشاركة و/video/1 وtwitter.com).
- الملفات: APK شامل واحد + ويندوز ZIP + لينكس tar.gz + SHA256SUMS.txt،
  والتحديث من داخل التطبيق كالمعتاد.

تنبيه: أداة للمحتوى العام فقط، وأنت مسؤول عن حقوق ما تحمّله. بُني بالذكاء الاصطناعي.

## English

- Fixed an Android bug that rejected every X link with "post id not found"
  despite a valid URL, caused by checking the URL match result twice.
  Usual link forms work again (share parameters, /video/1, twitter.com).

---

# v0.0.2 — إصلاح جلب X / X fetch fix

## بالعربية

- إصلاح عطل جلب روابط X: مسار syndication صار يرد 403 حتى على المنشورات
  العامة، فأضفنا مسارين احتياطيين (fxTwitter ثم vxTwitter) يستخرجان كل
  جودات mp4 المتاحة مع العنوان والصورة المصغرة، في أندرويد وويندوز ولينكس.
- رسائل خطأ أوضح تفرق بين منشور محذوف/حساب محمي وحد مؤقت وفشل المسارات.
- مسار أخير إضافي لروابط X عبر صفحات التضمين (og:video) إذا حجب Cloudflare
  واجهات fx/vx، ومهلات صارمة لكل مسار حتى لا يعلّق الجلب دقائق.
- اكتشاف HLS كامل من X: إذا خزّن X نسخة أعلى من سلم mp4 (مثل 1080p
  الحقيقية لبعض مقاطع Premium بينما mp4 يقف عند 720p) تظهر في الجودات
  وتُحمّل وتُدمج مع صوتها بدون إعادة ضغط. وإذا كان مصدر المقطع أكبر مما
  خزّنه X (مثل مصدر 1440p مخزّن بحد أقصى 720p) يوضح التطبيق ذلك صراحة:
  المعروض أعلى ما عند X فعليًا، ولا توجد نسخة أعلى عنده.
- الملفات: APK شامل واحد + ويندوز ZIP + لينكس tar.gz + SHA256SUMS.txt،
  والتحديث من داخل التطبيق كالمعتاد.

تنبيه: أداة للمحتوى العام فقط، وأنت مسؤول عن حقوق ما تحمّله. بُني بالذكاء الاصطناعي.

## English

- Fixed X link fetching: the syndication endpoint now returns 403 even for
  public posts, so fxTwitter and vxTwitter fallbacks extract every available
  mp4 quality with title and thumbnail on Android, Windows, and Linux.
- Clearer errors distinguishing deleted/protected posts, rate limits, and
  path failures.
- Extra last-resort X path via embed pages (og:video) when Cloudflare blocks
  the fx/vx APIs, plus strict per-path timeouts so fetching never hangs.
- Full X HLS discovery: when X stores a variant above the mp4 ladder
  (e.g. real 1080p for some Premium uploads while mp4 caps at 720p), it
  shows up in the quality list and downloads merged with its audio, no
  re-encode. When the upload source is bigger than what X stored (e.g. a
  1440p source kept at max 720p), the app says so plainly: what you see is
  the highest copy X actually has.
- Assets: one universal APK + Windows ZIP + Linux tar.gz + SHA256SUMS.txt,
  with in-app self-update as before.

Note: public content only; you are responsible for the rights to what you
download. Built with AI.

---

# v0.0.1 — أول إصدار منشور / First public release

## بالعربية

أول نسخة منشورة من Snatch — اخطف مقطعك بأعلى جودة وبدون علامة مائية على أندرويد وويندوز ولينكس.

- تحميل من TikTok بنسخة نظيفة بدون علامة مائية، ومن Instagram وX وYouTube
  بأعلى جودة متاحة (يوتيوب حتى 4K مع دمج الصوت)، وخيار الصوت فقط.
- حذف الموسيقى بالذكاء الاصطناعي على الجهاز نفسه: فيديو بدون موسيقى،
  أو صوت فقط، أو موسيقى فقط. النموذج يُنزّل مرة واحدة (66.8 MB).
- واجهة عربية مخصصة لكل جهاز: جوال، قابل للطي، تابلت، كروم بوك،
  تلفزيون أندرويد (ريموت)، وسطح مكتب واسع مع سحب وإفلات.
- أندرويد: ملف APK شامل لكل المعماريات + حزم مقسمة أخف.
  ويندوز: ZIP محمول. لينكس: tar.gz محمول.
- رقم النسخة الظاهر 0.0.1 لأنه أول إصدار منشور.
- كل النسخ تحدّث نفسها من داخل التطبيق؛ ما تحتاج تحمّل يدويًا من GitHub.

تنبيه: أداة للمحتوى العام فقط، وأنت مسؤول عن حقوق ما تحمّله.
المحتوى الخاص/المدفوع/المحمي بـDRM لا يتحمّل. بُني المشروع بالذكاء الاصطناعي.

## English

First public release of Snatch — snatch your clip at the highest quality, watermark-free for Android, Windows, and Linux.

- Download from TikTok (clean, no watermark), Instagram, X, and YouTube
  at the highest available quality (YouTube up to 4K with merged audio),
  plus an audio-only option.
- On-device AI music removal: video without music, vocals only, or
  instrumental only. The model downloads once (66.8 MB).
- Arabic RTL UI tailored per device: phone, foldable, tablet, Chromebook,
  Android TV (remote focus), and a wide desktop window with drag & drop.
- Android: one universal APK for all ABIs plus lighter per-ABI splits.
  Windows: portable ZIP. Linux: portable tar.gz.
- Version shown as 0.0.1 because this is the first published release.
- Every build self-updates in-app; no manual GitHub downloads needed.

Note: public content only; you are responsible for the rights to what you
download. Private/paid/DRM content is not downloadable. Built with AI.
