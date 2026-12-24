# Snatch — اخطف مقطعك

اخطف مقطعك بأعلى جودة — تطبيق عربي لتحميل مقاطعك الخاصة أو المرخّصة لك، مع حذف الموسيقى على الجهاز نفسه. اسم Snatch بمعنى خطف المقطع بسرعة.
Snatch your clip at the highest quality. An Arabic-first downloader for your own or licensed clips, with on-device music removal.

> **إفصاح:** بُني هذا المشروع بالكامل بمساعدة الذكاء الاصطناعي.
> **Disclosure:** This project was built entirely with AI assistance.

## التنزيل — Download

أحدث إصدار: **v0.0.2** من صفحة
[Releases](https://github.com/vire67/snatch/releases).

- **Android:** ملف APK شامل واحد يعمل على arm64 وarmeabi-v7a وx86_64
  (جوالات حديثة وقديمة، قابل للطي، تابلت، كروم بوك، محاكيات، تلفزيون أندرويد)،
  وتوجد حزم مقسمة أخف لكل معمارية.
- **Windows:** حزمة ZIP محمولة (فك الضغط وشغّل، دون تثبيت).
- **Linux:** حزمة tar.gz محمولة.

Android 7.0+ (API 24). عند التثبيت من خارج المتجر قد يطلب أندرويد السماح
بالتثبيت من هذا المصدر.

## المميزات — Features

- **TikTok** بجودة HD عند توفرها. لا تستخدمه لإزالة علامة مائية أو نسبة محتوى غيرك إليك.
- **Instagram وX وYouTube** بأعلى جودة متاحة من المصدر، ويوتيوب حتى 4K
  مع دمج الصوت في ملف واحد، وخيار «الصوت فقط» للمنصات الأربع. ومن X
  يكتشف التطبيق نسخ HLS الأعلى من سلم mp4 متى وُجدت (مثل 1080p الحقيقية
  لبعض مقاطع Premium)، ويوضح صراحة إذا كان مصدر المقطع أكبر مما خزّنه X.
- **حذف الموسيقى بالذكاء الاصطناعي على الجهاز** (نموذج UVR-MDX-NET Voc FT):
  من الفيديو يطلع مقطع فيديو بدون موسيقى افتراضيًا، أو صوت فقط بدون موسيقى،
  أو موسيقى فقط. النموذج (66.8 MB) يُنزّل مرة واحدة عند أول استخدام مع تحقق
  من بصمته، وبعدها المعالجة دون اتصال ودون رفع ملفاتك لأي خادم.
- واجهة عربية RTL مخصصة لكل جهاز: تنقل سفلي للجوال، شريط جانبي وعمودان
  للقابل للطي والتابلت والكروم بوك، وتركيز ريموت واضح لتلفزيون أندرويد،
  مع بحث وفرز في السجل وحجم خط قابل للضبط ومظهر فاتح/داكن/نظام.
- سجل وإعدادات محلية فقط: لا حسابات ولا تتبع.
- **تحديث ذاتي من داخل التطبيق** على أندرويد وويندوز ولينكس: يفحص إصدارات
  GitHub خلف الكواليس وينزّل نسخة منصتك ويثبّتها دون ما تحمّل يدويًا من
  GitHub (أندرويد يطلب ضغطة تأكيد النظام الواحدة فقط).

## الحدود بصراحة — Honest limits

- المحتوى الخاص أو المحذوف أو المدفوع أو المحمي بـDRM لا يتحمّل، ولا يوجد
  تجاوز لتسجيل الدخول.
- إنستغرام يقفل الجلب المباشر بدون حساب، فيعتمد التطبيق على خوادم Cobalt
  مجتمعية قد تتعطل مؤقتًا. وتيك توك يعتمد على خدمة tikwm للنسخة النظيفة.
- حذف الموسيقى ممتاز لكنه ليس سحرًا: الصدى والريفيرب والكورال قد يبقى
  منها أثر بسيط حسب المقطع، والمعالجة على أجهزة 32-bit قد تكون بطيئة.
- جودات يوتيوب العالية بصيغ AV1/VP9 تعتمد على دعم الجهاز لدمجها.
- حد X نفسه: التشغيل عنده 720p لغير المشتركين و1080p للمشتركين، ولا
  توجد عنده نسخة 1440p أبدًا؛ فإذا رُفع مقطع بمصدر 1440p خزّنه X بحد
  أقصى أقل، والتطبيق يعرض أعلى نسخة موجودة عنده فعليًا ويقول ذلك.

## إخلاء مسؤولية — Disclaimer

هذه أداة لتحميل **محتواك الخاص أو ما عندك إذن صريح بتحميله** فقط. كون المقطع عامًا لا يعني أن حقوقه سقطت. أنت وحدك المسؤول عن حقوق ما تحمّله
وعن استخدامك له، وعن الالتزام بشروط المنصات والقوانين المعمول بها.
المشروع غير تابع لـTikTok أو Instagram أو X أو YouTube ولا معتمد من أي منها،
ولا يتجاوز المحتوى الخاص أو المدفوع أو المحمي بـDRM.

This is a tool for downloading **your own content or content you are expressly licensed to download** only. Public visibility does not waive rights. You alone are
responsible for the rights to what you download and for complying with
platform terms and applicable law. This project is not affiliated with or
endorsed by TikTok, Instagram, X, or YouTube, and it does not bypass
private, paid, or DRM-protected content.

## البناء من المصدر — Build from source

أندرويد (Android): يحتاج JDK 17 وAndroid SDK (build-tools 34 + platform 34).

```bash
./build-apk.sh                                    # universal APK
ABIS="arm64-v8a" OUT_APK=app-arm64.apk ./build-apk.sh   # single-ABI split
```

السكربت خفيف بلا Gradle daemon (aapt2 + javac + d8 + apksigner) وينزّل
مكتبة ONNX Runtime من Maven Central عند الحاجة. توجد ملفات Gradle أيضًا.
التوقيع الافتراضي بمفتاح debug محلي يُنشأ عند أول بناء؛ لبناء إصدار رسمي
استخدم مفتاحك عبر `KEYSTORE=path/to/your.keystore`.

سطح المكتب (Desktop): انظر `desktop/README.md` داخل المستودع.

## الترخيص — License

MIT — انظر [LICENSE](LICENSE). نموذج حذف الموسيقى UVR-MDX-NET Voc FT من
مشروع Ultimate Vocal Remover ويُجلب من مصدره الرسمي عند أول استخدام،
ومكتبة ONNX Runtime من Microsoft بترخيص MIT.
