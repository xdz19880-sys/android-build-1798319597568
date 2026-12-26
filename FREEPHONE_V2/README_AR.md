# FREEPHONE V2 — نسخة محسّنة للبناء والاختبار

مشروع Android تجريبي للتواصل النصي داخل شبكة Wi-Fi محلية واحدة، دون SIM ودون الحاجة إلى إنترنت عام بعد اتصال الأجهزة بالشبكة المحلية.

## ما الذي تغير في هذه النسخة؟

- تحديث رقم النسخة إلى 1.1-prototype ورقم البناء إلى 2.
- رفع `targetSdk` من 32 إلى 35 لإصلاح فشل `:app:lintVitalRelease` بسبب `ExpiredTargetSdkVersion`.
- إضافة إعدادات Java/Kotlin 17 الصريحة.
- ضبط Android Gradle Plugin على 8.7.3 وKotlin على 2.0.21.
- ضبط Gradle على 8.9 في GitHub Actions، وهو الإصدار المتوافق مع Android Gradle Plugin 8.7.x.
- إصلاح GitHub Actions بحيث لا يعتمد على `./gradlew` غير الموجود في الملف الأصلي؛ يتم تثبيت Gradle 8.9 وتشغيل `gradle` مباشرة.
- إعادة محاولة البناء أربع مرات مع انتظار متزايد لتخفيف أخطاء HTTP 429 المؤقتة.
- تفعيل Gradle cache.
- تحسين إغلاق منافذ TCP وUDP عند إيقاف الشبكة.
- إضافة إزالة الأجهزة التي لم تعد ترسل إشارة اكتشاف.
- الحفاظ على اكتشاف UDP وإرسال TCP وتشفير AES-GCM.

## محتويات المشروع

- `settings.gradle`
- `build.gradle`
- `gradle.properties`
- `app/build.gradle`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/org/freephone/v1/MainActivity.kt`
- `.github/workflows/android.yml`

## متطلبات البناء

- JDK 17.
- Android SDK Platform 35.
- Android Gradle Plugin 8.7.3.
- Gradle 8.9.
- Android Studio حديث.

## البناء عبر GitHub Actions

1. فك ضغط المشروع.
2. ارفع محتويات مجلد `FREEPHONE_V2` إلى مستودع GitHub، مع إظهار المجلد `.github` المخفي.
3. افتح تبويب Actions.
4. اختر `FREEPHONE Android Build`.
5. اضغط Run workflow أو نفّذ Push إلى فرع main.
6. بعد نجاح البناء، افتح نتيجة التشغيل وابحث عن Artifact باسم `FREEPHONE-APK`.
7. نزّل الملف المضغوط الذي يحتوي على APK.

## البناء محلياً

افتح مجلد المشروع في Android Studio. إذا لم يكن Gradle 8.9 مثبتاً، يمكن تثبيته من Android Studio أو عبر بيئة Gradle محلية، ثم نفّذ من مجلد المشروع:

```bash
gradle --version
gradle assembleDebug assembleRelease
```

ملفات APK الناتجة:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

نسخة Release هنا غير موقعة بمفتاح نشر خاص. لا تنشرها على متجر قبل إعداد توقيع release وحماية مفاتيح التوقيع.

## اختبار ثلاثة هواتف

1. فعّل Hotspot على الهاتف A.
2. اربط الهاتفين B وC بنقطة الاتصال نفسها.
3. لا يلزم تشغيل بيانات الهاتف أو الإنترنت العام.
4. افتح التطبيق على الهواتف الثلاثة.
5. أدخل اسماً مختلفاً لكل هاتف.
6. أدخل عبارة المرور نفسها على الأجهزة الثلاثة (8 أحرف على الأقل).
7. اضغط بدء الشبكة وانتظر ظهور الأجهزة.
8. أرسل رسالة تجريبية.

إذا لم تظهر الهواتف، فقد تمنع نقطة الاتصال الاتصال بين العملاء (AP/client isolation). جرّب راوتر Wi-Fi محلياً يسمح باتصال الأجهزة ببعضها.

## حدود مهمة

هذه النسخة نموذج أولي وليست شبكة Mesh ولا تدعم المكالمات أو نقل الملفات أو التخزين المؤجل. جميع الأجهزة تشترك في عبارة مرور واحدة، لذلك لا تعتبر المصادقة وإدارة الهوية مكتملة. لا تستخدمها لحماية معلومات حساسة أو كمنتج إنتاجي قبل مراجعة أمنية واختبارات فعلية.

التشفير AES-256-GCM يحمي محتوى الرسالة أثناء النقل ضمن هذا النموذج، لكنه لا يعالج وحده انتحال هوية الأجهزة أو إعادة إرسال الحزم أو إدارة المفاتيح. كما أن رسائل اكتشاف الأجهزة UDP غير مشفرة.

## استكشاف أخطاء البناء

- `HTTP 429`: أعد تشغيل Workflow؛ توجد أربع محاولات وانتظار متزايد وذاكرة Gradle مؤقتة.
- `ExpiredTargetSdkVersion`: تأكد أن `targetSdk` في `app/build.gradle` هو 35 أو أعلى.
- `SDK location not found`: ثبّت Android SDK 35 في إعدادات Android Studio.
- `Unsupported class file major version`: تأكد من استخدام JDK 17.
- `Plugin requires Gradle 8.9`: تأكد من تشغيل Gradle 8.9.
- فشل تنزيل مستمر من Maven Central أو Google Maven قد يحتاج الانتظار أو إعادة المحاولة؛ لا يمكن لملف Workflow تجاوز حظر دائم من مزود المستودع.

## الخطوة التالية

بعد نجاح البناء واختبار الرسائل على الهواتف الثلاثة، يمكن إضافة تأكيد الاستلام وإعادة المحاولة وتبادل مفاتيح مستقل لكل جهاز ثم نقل الملفات.
