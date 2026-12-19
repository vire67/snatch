# v0.0.2 — إصلاح جلب X / X fetch fix

## بالعربية

- إصلاح عطل جلب روابط X: مسار syndication صار يرد 403 حتى على المنشورات
  العامة، فأضفنا مسارين احتياطيين (fxTwitter ثم vxTwitter) يستخرجان كل
  جودات mp4 المتاحة مع العنوان والصورة المصغرة، في أندرويد وويندوز ولينكس.
- رسائل خطأ أوضح تفرق بين منشور محذوف/حساب محمي وحد مؤقت وفشل المسارات.
- الملفات: APK شامل واحد + ويندوز ZIP + لينكس tar.gz + SHA256SUMS.txt،
  والتحديث من داخل التطبيق كالمعتاد.

تنبيه: أداة للمحتوى العام فقط، وأنت مسؤول عن حقوق ما تحمّله. بُني بالذكاء الاصطناعي.

## English

- Fixed X link fetching: the syndication endpoint now returns 403 even for
  public posts, so fxTwitter and vxTwitter fallbacks extract every available
  mp4 quality with title and thumbnail on Android, Windows, and Linux.
- Clearer errors distinguishing deleted/protected posts, rate limits, and
  path failures.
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
