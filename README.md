# HandTube — يوتيوب بنافذة عائمة تُتحكَّم باليد

تطبيق Android يعرض الكاميرا الخلفية بملء الشاشة، يرسم **هيكل اليد** (21 نقطة و21 عظمة) فوق الصورة
في الزمن الحقيقي، ويفتح **نافذة زجاجية عائمة** بداخلها YouTube حقيقي. تتحكّم في النافذة كاملة بيدك:
مؤشر افتراضي يتبع السبابة، وقرصة = نقرة، وقرصة + سحب = تمرير أو تحريك النافذة، وقبضة = تشغيل/إيقاف.

> هذا الإصدار (3.0.0) يستبدل فكرة المكعبات ثلاثية الأبعاد في الإصدارين 1.x/2.x (ARCore) بفكرة
> «نافذة يوتيوب تُدار باليد». الإصداران القديمان باقيان في الوسوم `v1.0.0` و`v2.0.0` على GitHub.

---

## 1. نظرة سريعة

| العنصر | التقنية |
|---|---|
| اللغة | **Kotlin** (Gradle Kotlin DSL) |
| الكاميرا | **CameraX** 1.4.2: `PreviewView` (معاينة) + `ImageAnalysis` (YUV_420_888، 640×480) مع `ViewPort` مشترك |
| تتبّع اليد | **MediaPipe Tasks Vision** 0.10.21 — `HandLandmarker` (21 نقطة × يدين، `LIVE_STREAM`) |
| تنعيم الحركة | **One-Euro filter** لكل نقطة + مؤشر، يُحسب عند معدّل تحديث الشاشة (60/120 هرتز) لا عند معدّل الاستدلال |
| النافذة | `WebView` حقيقي على `m.youtube.com` داخل إطار زجاجي قابل للتحريك والتحجيم |
| الإدخال | حقن أحداث لمس (`MotionEvent`) في الـ WebView من المؤشر اليدوي + أزرار شريط العنوان (رجوع/رئيسية/تحديث) |
| النواة الأصلية | **Android NDK** r27 + CMake 3.22.1 — تحويل YUV→RGBA في C++ (`libhandar_native.so`) مع بديل Kotlin مطابق |
| الواجهة | Overlay مرسوم بالكانفاس: الهيكل، المؤشر، حلقة تقدّم القرصة، تلميحات عربية |
| الحد الأدنى | Android 8.0 (API 26) + كاميرا خلفية + إنترنت (ليوتيوب) |
| الاتجاه | عمودي (Portrait) فقط |

---

## 2. الإيماءات

| الإيماءة | النتيجة |
|---|---|
| **السبابة مرفوعة** | المؤشر الافتراضي يتبع طرف السبابة (مع تكبير حركة ×1.35 حول مركز الشاشة لتصل للأطراف بسهولة) |
| **قرصة سريعة** (إبهام + سبابة) ثم فتح | **نقرة** في موضع المؤشر داخل YouTube (زر، فيديو، حقل بحث…) |
| **قرصة مع سحب** داخل النافذة | **تمرير الصفحة** (سحب باللمس: أعلى/أسفل) أو تحديد نص |
| **قرصة على شريط العنوان** مع سحب | **تحريك النافذة** في أي مكان على الشاشة |
| **قرصة على مقبض الزاوية** (◢ أسفل يمين) مع سحب | **تحجيم النافذة** (260dp × 220dp كحد أدنى) |
| **قرصة على أزرار العنوان** (‹ / ⌂ / ↻) | رجوع / العودة لصفحة يوتيوب الرئيسية / تحديث |
| **قبضة مغلقة 0.65 ثانية** | **تشغيل / إيقاف** الفيديو الحالي (عبر JavaScript على عنصر `<video>`) |
| **كفّان مفتوحتان ومتباعدتان ثانية** | إظهار / إخفاء النافذة (الهيكل والمؤشر يبقيان) |

**تفاصيل تهمّ الدقة**

- أثناء القرصة يتحرك المؤشر بإزاحة **الرسغ** لا بطرف السبابة، لأن السبابة تنثني عند القرص؛ النتيجة
  نقرة ثابتة بلا اهتزاز وسحب سلس.
- القرصة تبدأ عند `المسافة(4,8) / حجم الكف < 0.45` وتنتهي عند `> 0.65` (Hysteresis) مع تثبيت
  على إطارين، فلا تتكرر النقرات من الاهتزاز.
- إذا لم تُحرّك المؤشر أكثر من `10px` أثناء القرصة تُعتبر **نقرة** وتُرسل عند الإفلات؛ النقرة
  تُرسل كـ DOWN+UP في نفس الموضع، فلا تتحول إلى ضغطة طويلة بالخطأ.
- الهيكل مرسوم فوق صورة الكاميرا مباشرة (اليد اليمنى سماوية واليسرى بنفسجية) ولا يتأثر بتكبير المؤشر.

---

## 3. البناء والتشغيل

### المتطلبات

- **Android Studio** (Ladybug 2024.2+) مع JDK 17، وNDK 27.0.12077973 وCMake 3.22.1 (من SDK Manager).
- هاتف Android حقيقي **API 26+** بكاميرا خلفية واتصال إنترنت.
- أو سطر الأوامر:
  ```bash
  sdkmanager "platforms;android-34" "build-tools;34.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
  ```

### الطريقة 1: Android Studio

1. `File → Open` واختر مجلد المشروع.
2. انتظر Gradle Sync (ينزّل المكتبات ونموذج اليد موجود أصلاً في `app/src/main/assets`).
3. وصّل الهاتف واضغط **Run ▶**، ثم امنح إذن الكاميرا.

### الطريقة 2: سطر الأوامر

```bash
./gradlew assembleDebug          # بناء APK (يشمل ترجمة C++ بالـ NDK)
./gradlew installDebug           # تثبيت على الجهاز المتصل
./gradlew testDebugUnitTest      # 11 اختبار وحدة على JVM
./gradlew lintDebug              # فحص Lint

# اختبار النواة الأصلية على الحاسوب (بدون NDK، g++/clang++ فقط):
app/src/main/cpp/tests/run_host_test.sh
```

- ناتج البناء: `app/build/outputs/apk/debug/app-debug.apk` و`app/build/outputs/apk/release/app-release.apk`.
- نسخ جاهزة: `dist/HandTube-3.0.0.apk` (release موقّعة) و`dist/HandTube-debug.apk` — وهي نفسها
  المرفقة في صفحة **Releases** على GitHub:
  ```bash
  adb install -r dist/HandTube-3.0.0.apk
  ```

### توقيع نسخة release

يقرأ `app/build.gradle.kts` بيانات التوقيع من `signing.properties` (غير مرفوع للمستودع):

```bash
cp signing.properties.example signing.properties          # ثم عدّل كلمة المرور
keytool -genkeypair -keystore signing/handar-release.jks -alias handar \
        -keyalg RSA -keysize 2048 -validity 10000
./gradlew assembleRelease
```

بدون `signing.properties` تُبنى نسخة release غير موقّعة ولا يفشل البناء.

### بنية المشروع

```
HandAR/
├── app/src/main/
│   ├── AndroidManifest.xml                  # كاميرا + إنترنت، عمودي
│   ├── assets/hand_landmarker.task          # نموذج MediaPipe
│   ├── cpp/
│   │   ├── CMakeLists.txt                   # libhandar_native.so
│   │   ├── handar_yuv.h / .cpp              # تحويل YUV_420_888 → RGBA
│   │   ├── jni_bridge.cpp                   # nativeYuvToRgba
│   │   └── tests/host_test.cpp              # اختبار النواة على الحاسوب
│   └── java/com/handart/ar/
│       ├── MainActivity.kt                  # الواجهة + حلقة Choreographer + الكاميرا
│       ├── camera/CameraController.kt       # CameraX: PreviewView + ImageAnalysis + ViewPort
│       ├── core/
│       │   ├── AppConfig.kt                 # كل قيم الضبط
│       │   ├── OneEuroFilter.kt             # مرشّح One-Euro
│       │   ├── HandSmoother.kt              # تنعيم الهيكل + قياسات الإيماءات + ScreenMap
│       │   ├── GestureController.kt         # المؤشر، النقر، السحب، التحريك، التحجيم
│       │   └── YuvConverter.kt              # بديل Kotlin لتحويل YUV
│       ├── nativecore/NativeCore.kt         # جسر JNI
│       ├── tracking/
│       │   ├── HandLandmark.kt              # فهارس النقاط + وصلات الهيكل
│       │   ├── HandFrame.kt                 # لقطة نتائج ثابتة
│       │   ├── CameraFrameConverter.kt      # ImageProxy → Bitmap
│       │   └── HandTrackingEngine.kt        # MediaPipe LIVE_STREAM
│       └── ui/
│           ├── YouTubeWindowView.kt         # النافذة الزجاجية + WebView + الأزرار
│           └── HandOverlayView.kt           # الهيكل + المؤشر + التلميحات
└── app/src/test/java/com/handart/ar/
    ├── HandMathTest.kt                      # 10 اختبارات: المرشّح، القياسات، الخريطة، التنعيم
    └── YuvConverterTest.kt                  # اختبار YUV
```

---

## 4. كيف يعمل

```
┌────────────────────────────── MainActivity (UI thread) ──────────────────────────────┐
│  PreviewView (كاميرا)  ·  YouTubeWindowView (WebView)  ·  HandOverlayView (هيكل/مؤشر)  │
└───────────────┬───────────────────────────────────────────────────────────────────────┘
                │ CameraX: Preview + ImageAnalysis (YUV_420_888, ViewPort مشترك)
                ▼  (analysis thread)
        HandTrackingEngine.submit(ImageProxy)
        ├─ تقييد المعدل (30 fps) وإسقاط الإطارات الفائضة فوراً
        ├─ worker thread: CameraFrameConverter (C++ YUV→RGBA) → Bitmap
        └─ MediaPipe HandLandmarker.detectAsync (GPU→CPU fallback)
                │  HandFrame: 21 نقطة × يدين بإحداثيات الصورة المعتدلة
                ▼  (Choreographer @ 60/120 Hz)
        HandSmoother.update(frame, t, w, h)
        ├─ ScreenMap: إحداثيات الصورة → بكسل الشاشة (نفس اقتصاص المعاينة)
        ├─ One-Euro filter لكل إحداثي (21 × 2 × يدين)
        └─ Pinch hysteresis + تثبيت إطارين، قبضة/كف مفتوح
                │  SmoothedHand (بكسل)
                ▼
        GestureController.update(hands, t, dt, w, h)
        ├─ مؤشر = طرف السبابة × CURSOR_GAIN (أو إزاحة الرسغ أثناء القرصة)
        ├─ نقرة = قرصة قصيرة بلا حركة → DOWN+UP في WebView
        ├─ سحب = قرصة + حركة → DOWN/MOVE/UP في WebView (تمرير)
        ├─ شريط العنوان → تحريك النافذة · المقبض → تحجيمها · الأزرار → رجوع/رئيسية/تحديث
        └─ قبضة 0.65s → play/pause عبر JS · كفّان 1s → إظهار/إخفاء النافذة
                ▼
        HandOverlayView.onDraw: الهيكل (خطوط + مفاصل) + المؤشر + حلقة القرصة + التلميحات
```

**الخيوط**

- **UI thread**: حلقة `Choreographer` — التنعيم، الإيماءات، حقن اللمس، رسم الـ Overlay.
- **Analysis thread**: استلام إطارات CameraX وتقييد المعدل (الإطارات الفائضة تُغلق فوراً).
- **Worker thread**: تحويل YUV→RGBA ثم `detectAsync` (غير متزامن)؛ النتيجة تُنشر عبر `HandFrame`.
- **MediaPipe**: استدلال غير متزامن على GPU (أو CPU تلقائياً).

**لماذا التحكم صار ألسن؟**

1. **التنعيم عند 60/120 هرتز** بدل 24/30: الهيكل والمؤشر يتحركان كل إطار شاشة رغم أن الاستدلال
   30 مرة بالثانية؛ One-Euro يقلّل الاهتزاز عند السكون ويقلّل التأخير عند الحركة السريعة.
2. **محاذاة دقيقة مع المعاينة**: استخدام `ViewPort` المشترك يجعل صورة التحليل مقصوصة بنفس طريقة
   المعاينة، فيلتصق الهيكل بالإصبع مهما كانت نسبة الشاشة.
3. **نقرة ثابتة**: المؤشر أثناء القرصة يتحرك بإزاحة الرسغ، والقرصة تحتاج تثبيت إطارين مع Hysteresis.
4. **وصول أسهل للأطراف**: تكبير حركة المؤشر ×1.35 حول مركز الشاشة (الهيكل نفسه لا يتكبّر).
5. **قرارات واضحة**: النقرة تُرسل عند الإفلات فقط إذا لم تتحرك اليد، فتُلغى النقرات غير المقصودة
   والضغطات الطويلة.

---

## 5. الاختبارات

```bash
./gradlew testDebugUnitTest
```

| الاختبار | يتحقق من |
|---|---|
| `OneEuroFilterTest` (3) | تمرير أول عيّنة، تنعيم القفزة ثم التقارب، إعادة الضبط، ثبات الإشارة |
| `HandMetrics` (4) | نسبة القرصة، القبضة/الكف المفتوح، تكبير المؤشر وتقييده، خريطة Center-crop |
| `HandSmootherTest` (3) | تحويل النقاط إلى بكسل وتقارب التنعيم، Hysteresis القرصة وتثبيتها، اختفاء اليد وإعادة الضبط |
| `YuvConverterTest` (1) | تحويل YUV_420_888→RGBA (بما فيه `pixelStride=2`) يطابق المتجه المرجعي في C++ |

اختبار النواة الأصلية على الحاسوب:

```bash
app/src/main/cpp/tests/run_host_test.sh
#   yuv: 8 pixels match the reference vector
#   all native checks passed
```

---

## 6. أهم قيم الضبط (`core/AppConfig.kt`)

| القيمة | الافتراضي | الأثر |
|---|---|---|
| `ANALYSIS_FPS_NORMAL` | `30` | معدّل استدلال MediaPipe؛ خفّضه عند الحرارة |
| `CURSOR_GAIN` | `1.35` | تكبير حركة المؤشر حول مركز الشاشة (قيمة أكبر = وصول أسهل للأطراف) |
| `SKELETON_MIN_CUTOFF / BETA` | `1.1 / 0.004` | تنعيم الهيكل: أصغر = أهدأ عند السكون، أكبر = أسرع استجابة |
| `CURSOR_MIN_CUTOFF / BETA` | `1.6 / 0.010` | تنعيم المؤشر |
| `PINCH_ON / PINCH_OFF` | `0.45 / 0.65` | حساسية القرصة (قلّل `PINCH_ON` إذا كانت القرصة صعبة) |
| `PINCH_STABLE_FRAMES` | `2` | عدد الإطارات المطلوبة لتأكيد تغيّر القرصة |
| `DRAG_THRESHOLD_PX` | `10` | الحركة التي تحوّل القرصة من نقرة إلى سحب |
| `FIST_HOLD_SECONDS` | `0.65` | مدة القبضة لتشغيل/إيقاف الفيديو |
| `TWO_PALM_HOLD_SECONDS` | `1.0` | مدة الكفّين لإظهار/إخفاء النافذة |
| `WINDOW_WIDTH/HEIGHT_FRACTION` | `0.92 / 0.58` | الحجم الابتدائي للنافذة |
| `WINDOW_MIN_WIDTH/HEIGHT_DP` | `260 / 220` | الحد الأدنى للتحجيم |
| `YOUTUBE_URL` | `https://m.youtube.com` | الصفحة التي تُفتح في النافذة |

---

## 7. استكشاف الأخطاء

| المشكلة | السبب / الحل |
|---|---|
| «يلزم إذن الكاميرا» | امنح الإذن من البطاقة أو من إعدادات النظام ثم عُد للتطبيق |
| شاشة سوداء داخل النافذة | لا يوجد إنترنت أو YouTube محجوب؛ تحقق من الاتصال واضغط ↻ |
| «Open in app» أو روابط لا تعمل | التطبيق يمنع `intent://` و`youtube://` ويبقي التصفح داخل النافذة عمداً |
| الهيكل يبتعد عن الإصبع | تأكد أن المعاينة والتحليل يستخدمان نفس `ViewPort` (مضبوطان في `CameraController`) وأن الاتجاه عمودي |
| المؤشر يرتجف | خفّض `SKELETON/CURSOR_MIN_CUTOFF` قليلاً، أو حسّن الإضاءة وأبعد اليد عن الخلفية المزدحمة |
| القرصة صعبة | قرّب الإبهام والسبابة حتى تمتلئ الحلقة السماوية حول المؤشر، أو ارفع `PINCH_ON` إلى 0.5 |
| النقرات لا تصل لـ YouTube | تأكد أن المؤشر داخل النافذة (يتحول لونه للسماوي) وأن القرصة أقل من ~0.6 ثانية وبلا حركة |
| بطء / حرارة | خفّض `ANALYSIS_FPS_NORMAL` إلى 24 و`MAX_HANDS` إلى 1، وأغلق النافذة (كفّان) عند عدم الحاجة |
| فشل البناء: `NDK not configured` / `CMake … not found` | ثبّت `ndk;27.0.12077973` و`cmake;3.22.1` من SDK Manager |

---

## 8. حدود معروفة

- **YouTube داخل WebView**: يعمل بالإنترنت ويتطلب تحميل الصفحة؛ بعض المحتوى المحمي (DRM) أو البث
  المباشر قد لا يعمل بنفس جودة تطبيق YouTube الرسمي.
- **الكتابة**: البحث يحتاج لوحة مفاتيح الجهاز (تُفتح تلقائياً عند النقر على حقل البحث)؛ لا توجد
  لوحة مفاتيح افتراضية باليد.
- **الإيماءات أحادية البعد نسبياً**: المؤشر يتحرك في المستوى فقط، والعمق (بعد اليد عن الكاميرا) لا
  يُستخدم إلا لتقدير حجم الكف في نسب القرصة.
- **يد واحدة أساسية**: اليد المفضّلة هي المسجّلة كـ «Right» (أو أي يد إن وُجدت واحدة)؛ الإيماءة
  الثنائية الوحيدة هي إظهار/إخفاء النافذة.
- **الأداء**: استدلال MediaPipe 30 مرة/ثانية + WebView فيديو في نفس الوقت يحتاج جهازاً متوسطاً أو
  أحدث؛ الوضع الاقتصادي غير تلقائي بعد (عدّل `ANALYSIS_FPS_NORMAL` يدوياً).

---

## 9. الاعتمادات

- [MediaPipe Tasks Vision](https://developers.google.com/mediapipe) — Apache 2.0، نموذج `hand_landmarker` (float16).
- [AndroidX CameraX](https://developer.android.com/jetpack/androidx/releases/camera) — Apache 2.0.
- [Kotlin](https://kotlinlang.org) / Gradle / Android Gradle Plugin.
- YouTube علامة تجارية لشركة Google LLC؛ التطبيق يعرض موقع YouTube الرسمي داخل WebView فقط.

> أذونات التطبيق: **الكاميرا** و**الإنترنت** فقط. لا تخزين ولا موقع.
