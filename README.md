# HandAR — Hand-Controlled Mixed Reality (AR)

تطبيق **واقع معزز حقيقي** لنظام Android مبني على **ARCore**: الكاميرا الخلفية تملأ الشاشة، والمكعبات
تُثبَّت في **فضاء العالم** (تبقى في مكانها في الغرفة عندما تحرّك الهاتف)، وARCore يكتشف الأسطح الحقيقية
(أرضية/طاولة/جدار) فيعرضها كأسطح شبه شفافة ويسمح بوضع المكعب عليها. تتبّع اليد يعمل بالذكاء الاصطناعي
(MediaPipe Hand Landmarker) على صورة ARCore، والمجسّمات تُرسم بمحرّك OpenGL ES 3.0 مع إضاءة وتوهّج
(Bloom)، وواجهة زجاجية شفافة (Glassmorphism). كل التحكم يتم بالإيماءات — يمكنك إخفاء الواجهة والاستمرار
بالإيماءات فقط.

> **المشروع كامل وقابل للتشغيل**: ARCore (جلسة + تتبّع حركة + كشف أسطح + Hit Test) + تتبّع يد حقيقي +
> فيزياء في فضاء العالم + مؤثرات بصرية + اختبارات وحدة. نواة الفيزياء وتوليد المجسّم وتحويل صورة الكاميرا
> YUV→RGBA مكتوبة بـ **C++ عبر Android NDK** (`libhandar_native.so`)، مع بديل Kotlin مطابق تماماً.
> ملفّات APK المبنية مرفقة بصفحة **Releases** في المستودع (ونسخ محلية في `dist/`).

---

## 1. نظرة سريعة

| العنصر | التقنية |
|---|---|
| اللغة | **Kotlin** (Gradle Kotlin DSL) |
| الكاميرا + التتبّع | **ARCore** 1.45.0 (`Session` + `Frame`): تتبّع حركة، كشف أسطح أفقي/عمودي، Hit Test، معايرة الكاميرا، وخلفية OES texture |
| تتبّع اليد | **MediaPipe Tasks Vision** 0.10.21 — `HandLandmarker` (21 نقطة × يدين، `LIVE_STREAM`) على صورة ARCore (CPU image) |
| الرسوم ثلاثية الأبعاد | **OpenGL ES 3.0** عبر `GLSurfaceView` (مشروع GLSL 300 es) بمصفوفات عرض/إسقاط ARCore |
| الفيزياء | نواة **C++17** أصلية (`libhandar_native.so`) عبر JNI: تصادمات كروية، تخميد، دوران بالكواتيرنيون — بلا جاذبية في فضاء العالم — مع بديل Kotlin مطابق |
| النواة الأصلية | **Android NDK** r27 + CMake 3.22.1 — شبكة المكعب + خطوة الفيزياء + تحويل YUV→RGBA بنداء JNI واحد |
| المؤثرات | Superellipsoid cubes، إضاءة نصف كروية + 3 مصادر، Fresnel rim، **Bloom** بنصف الدقة، وأسطح ARCore شبه شفافة |
| الواجهة | Glassmorphism مرسوم بالكانفاس (أزرار، لوحة خصائص، HUD للمؤشر) |
| الحد الأدنى | Android 8.0 (API 26) + OpenGL ES 3.0 + كاميرا خلفية + **ARCore** (مثبّت أو يُثبَّت تلقائياً) |
| الاتصال | يعمل **أوفلاين بالكامل** (تمت إزالة أذونات الشبكة التي تضيفها MediaPipe) |

---

## 2. الإيماءات (Hand Gestures)

| الإيماءة | النتيجة |
|---|---|
| **قرصة ثم فتح** (إبهام + سبابة) في فراغ | وضع مكعب ثلاثي الأبعاد تحت المؤشر: **فوق السطح الحقيقي** إن كان ARCore قد اكتشفه، وإلا على عمق `SPAWN_DEPTH` أمام الكاميرا — مع Spawn Animation |
| **قرصة على مكعب + تحريك اليد** | إمساك المكعب وتحريكه في **فضاء العالم** على مستوى يواجه الكاميرا (اتجاه + عمق) |
| **تدوير اليد أثناء الإمساك** | تدوير المكعب حول محاوره الثلاثة (يُحسب من إطار راحة اليد ثلاثي الأبعاد) |
| **دفع اليد للأمام** (نحو الكاميرا) | دفع المكعب بعيداً عن الكاميرا (يزداد العمق) — والعكس عند السحب للخلف |
| **قرصة بكلتا اليدين** على المكعب | إبعاد اليدين = تكبير، تقريبهما = تصغير (مع تحريك بالنقطة الوسطى) |
| **قبضة يد لمدة ثانية** مع وجود مكعب محدّد | حذف المكعب (يظهر قوس تقدّم حول المؤشر) |
| **كفّان مفتوحتان ومتباعدتان لثانية** | إظهار / إخفاء الواجهة الزجاجية بالكامل |
| **تحويم السبابة قرب مكعب** | تحديد المكعب + توهّج (Glow) |

**ملاحظات عملية**

- قرّب الإبهام والسبابة حتى يتحول لون المؤشر إلى السماوي ويمتلئ القرص الداخلي (مؤشر Pinch).
- القرصة تبدأ عند `نسبة المسافة < 0.42` وتنتهي عند `> 0.62` (Hysteresis) مع تثبيت على مدى إطارين لمنع الاهتزاز.
- الإمساك بمكعب لا ينشئ مكعباً جديداً عند فتح الأصابع؛ الإنشاء يحدث فقط عند القرصة في الفراغ.
- المكعبات **مثبّتة في المكان**: حرّك الهاتف يميناً/يساراً أو أدره وستراها تبقى في مكانها في الغرفة.
- إن لم يظهر أي سطح بعد، حرّك الهاتف ببطء لتمسح الأرضية/الطاولة حتى تظهر الحدود السماوية، ثم انقر باليد.
- المكعبات لا تسقط: بعد الإفلات تبقى في مكانها (تخميد قوي يوقف أي اندفاع خلال ثانية).
- إذا أردت إعادة تشغيل التحكم بالإيماءات فقط: اضغط **Hide UI** أو استخدم إيماءة الكفّين المفتوحتين.

---

## 3. البناء والتشغيل

### المتطلبات

- **Android Studio** (Ladybug 2024.2 أو أحدث) مع JDK 17 (مضمّن مع الاستوديو).
  الاستوديو يقترح تلقائياً تثبيت **NDK 27.0.12077973** و**CMake 3.22.1** عند أول Sync (يُثبَّتان من
  SDK Manager ← SDK Tools ← NDK (Side by side) / CMake).
- هاتف Android حقيقي **API 26+** يدعم OpenGL ES 3.0 وكاميرا خلفية **وARCore** (معلن في
  `uses-feature android.hardware.camera.ar`). إن لم يكن ARCore مثبّتاً يقترح التطبيق تثبيته من Play Store
  عبر `ArCoreApk.requestInstall` تلقائياً عند أول تشغيل.
  (المحاكي غير مُوصى به: لا تتبّع حركة ولا كاميرا حقيقية ولا مكتبة MediaPipe x86_64.)
- أو سطر الأوامر: JDK 17+ و Android SDK (Platform 34 + Build-Tools 34.0.0 + NDK 27.0.12077973 + CMake 3.22.1):
  ```bash
  sdkmanager "platforms;android-34" "build-tools;34.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
  ```

### الطريقة 1: Android Studio

1. `File → Open` واختر مجلد `HandAR`.
2. انتظر Gradle Sync (سيُنزّل تلقائياً Gradle 8.9 والمكتبات ونموذج اليد الموجود أصلاً في `app/src/main/assets`).
3. وصّل الهاتف (USB Debugging) واضغط **Run ▶**.
4. عند أول تشغيل امنح إذن الكاميرا.

### الطريقة 2: سطر الأوامر

```bash
cd HandAR

# إن لم يكن SDK مُعرّفاً في ANDROID_HOME أنشئ local.properties:
# echo "sdk.dir=/path/to/Android/sdk" > local.properties

./gradlew assembleDebug          # بناء APK (يشمل ترجمة C++ بالـ NDK)
./gradlew installDebug           # تثبيت على الجهاز المتصل
./gradlew testDebugUnitTest      # تشغيل اختبارات الوحدة (26 اختباراً)
./gradlew lintDebug              # فحص Lint

# اختبار النواة الأصلية على الحاسوب (بدون NDK، بمترجم g++/clang++):
app/src/main/cpp/tests/run_host_test.sh
```

- ناتج البناء: `app/build/outputs/apk/debug/app-debug.apk` (و`app-release.apk` لنسخة release)
- نسخ جاهزة للتثبيت المباشر: `dist/HandAR-2.0.0.apk` (release موقّعة) و`dist/HandAR-debug.apk` —
  وهي نفسها المرفقة في صفحة **Releases** على GitHub
  ```bash
  adb install -r dist/HandAR-2.0.0.apk
  ```

### توقيع نسخة release

يقرأ `app/build.gradle.kts` بيانات التوقيع من `signing.properties` في جذر المشروع (غير مرفوع للمستودع):

```bash
cp signing.properties.example signing.properties          # ثم عدّل كلمة المرور
keytool -genkeypair -keystore signing/handar-release.jks -alias handar \
        -keyalg RSA -keysize 2048 -validity 10000
./gradlew assembleRelease
```

بدون `signing.properties` تُبنى نسخة release **غير موقّعة** ولا يفشل البناء — أما `assembleDebug` فيعمل دائماً.

### البنية الداخلية للمشروع

```
HandAR/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/        # Gradle Wrapper 8.9
├── dist/HandAR-2.0.0.apk / HandAR-debug.apk       # APK جاهز (release / debug)
├── README.md
└── app/
    ├── build.gradle.kts                           # externalNativeBuild (CMake) + ndkVersion
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── assets/hand_landmarker.task        # نموذج MediaPipe (7.8 MB)
        │   ├── res/…                              # أيقونة تكيفية، ألوان، سلاسل، ثيم
        │   ├── cpp/                               # ← النواة الأصلية C++17 (NDK)
        │   │   ├── CMakeLists.txt                 # libhandar_native.so
        │   │   ├── handar_math.h                  # Vec3 / Quat مساعدة
        │   │   ├── handar_mesh.h / .cpp           # توليد شبكة Superellipsoid
        │   │   ├── handar_physics.h / .cpp        # خطوة الفيزياء (16 float لكل مكعب)
        │   │   ├── handar_yuv.h / .cpp            # تحويل YUV420→RGBA (كاميرا ARCore)
        │   │   ├── jni_bridge.cpp                 # واجهة JNI (ثلاث دوال فقط)
        │   │   └── tests/
        │   │       ├── host_test.cpp              # مقارنة النواة مع القيم الذهبية
        │   │       └── run_host_test.sh           # g++ -O2 → تشغيل الاختبار
        │   └── java/com/handart/ar/
        │       ├── MainActivity.kt                # تجميع الواجهة + دورة حياة ARCore
        │       ├── arcore/
        │       │   └── ArCoreSession.kt           # جلسة ARCore + تثبيت ARCore + الضبط
        │       ├── core/
        │       │   ├── AppConfig.kt               # كل قيم الضبط في مكان واحد
        │       │   ├── Vec3.kt / Quat.kt          # رياضيات ثلاثية الأبعاد
        │       │   ├── WorldCamera.kt             # كاميرا العالم: view/projection + أشعة الشاشة
        │       │   ├── HandScreenMapper.kt        # تحويل نقاط الصورة إلى الشاشة (من ARCore)
        │       │   └── YuvConverter.kt            # تحويل YUV→RGBA (بديل Kotlin)
        │       ├── nativecore/NativeCore.kt       # جسر JNI (loadLibrary + external funs)
        │       ├── tracking/
        │       │   ├── HandLandmark.kt            # فهارس النقاط الـ21
        │       │   ├── HandFrame.kt               # لقطة نتائج ثابتة (immutable)
        │       │   ├── CameraFrameConverter.kt    # صورة ARCore (YUV) → MediaPipe Image
        │       │   └── HandTrackingEngine.kt      # MediaPipe HandLandmarker
        │       ├── scene/
        │       │   ├── CubeObject.kt              # حالة كل مكعب
        │       │   ├── PhysicsSolver.kt           # مسار أصلي (JNI) + بديل Kotlin مرجعي
        │       │   └── SceneController.kt         # الإيماءات + HUD
        │       ├── render/
        │       │   ├── ArRenderer.kt              # حلقة الرسم: ARCore + مشهد + إدارة تكيفية للأداء
        │       │   ├── CameraBackgroundRenderer.kt# خلفية ARCore (OES texture + UV)
        │       │   ├── PlaneRenderer.kt           # الأسطح المكتشفة (شبكة شبه شفافة)
        │       │   ├── CubeMesh.kt                # شبكة المكعب (أصلي، وبديل Kotlin)
        │       │   ├── CubeRenderer.kt            # برنامج الإضاءة + وضع Emissive
        │       │   ├── GlowRenderer.kt            # Bloom (FBO + Gaussian)
        │       │   └── GlUtil.kt
        │       └── ui/
        │           ├── HudOverlayView.kt          # المؤشر + مؤشرات Pinch/Fist + الشريط العلوي
        │           ├── GlassButton.kt             # زر زجاجي
        │           ├── GlassPanelView.kt          # لوحة زجاجية
        │           ├── PropertiesPanelView.kt     # خصائص المكعب (حجم/لون)
        │           ├── ColorRowView.kt            # لوحة الألوان
        │           └── HudSnapshot.kt             # نموذج حالة الـ HUD
        └── test/
            ├── java/com/handart/ar/
            │   ├── SceneControllerTest.kt         # محاكاة إيماءات + كاميرا AR متحركة (14 اختباراً)
            │   ├── MathTest.kt                    # إسقاط/كواتيرنيون/تكامل (9 اختبارات)
            │   ├── NativeParityTest.kt            # تطابق البديل Kotlin مع القيم الذهبية (2)
            │   └── YuvConverterTest.kt            # تطابق تحويل YUV→RGBA مع المتجه المرجعي (1)
            └── resources/
                ├── physics_golden.txt             # 8 مكعبات × 240 خطوة × 5 نقاط تحقق
                └── mesh_golden.txt                # 1881 رأساً + 10752 مثلثاً
```

---

## 4. المعمارية

```
┌──────────────────────────── MainActivity (UI thread) ────────────────────────────┐
│  GLSurfaceView  ·  HudOverlayView  ·  GlassPanelView  ·  PropertiesPanelView      │
└───────────────┬──────────────────────────────────────────────────────────────────┘
                │
  ARCore Session│  (Camera2 + Motion Tracking + Plane Detection + Hit Test)
  ──────────────┼────────────────────────────────────────────┐
                ▼                                            ▼
        ArRenderer.onDrawFrame                     frame.acquireCameraImage()
        ├─ session.update() → Frame                (CPU image YUV_420_888)
        ├─ frame.camera → WorldCamera                       │  (GL thread, throttled 24/15 fps)
        │    view / projection / pose                       ▼
        ├─ frame.transformCoordinates2d             CameraFrameConverter
        │    → HandScreenMapper                     (native YUV→RGBA، ثم MediaPipe Image)
        │    (IMAGE_NORMALIZED → VIEW_NORMALIZED)           │
        ├─ frame.hitTest(u,v) → SceneController.hitTest     ▼
        │                                           HandTrackingEngine (MediaPipe)
        │                                           LIVE_STREAM (GPU→CPU fallback)
        │                                                    │  HandFrame (volatile)
        │                                                    ▼
        ├─ SceneController.update(dt, frame) ◄───────────────┘
        │   ├─ HandRuntime: Pinch/Fist/Open، عمق، اتجاه ثلاثي الأبعاد
        │   ├─ آلة حالات: Grab / Two-hand / Delete / HUD pose
        │   ├─ PhysicsSolver.step ──JNI──► libhandar_native.so (C++17)
        │   └─ HudSnapshot (30 Hz)
        ▼
        ├─ 1) CameraBackgroundRenderer.draw   (OES + UV من ARCore)
        ├─ 2) PlaneRenderer.draw              (الأسطح المكتشفة شبه الشفافة)
        ├─ 3) CubeRenderer.drawCube           (إضاءة + Fresnel + تحديد)
        └─ 4) GlowRenderer                    (Bloom لنصف الدقة + دمج جمعي)
```

**الخيوط (Threads)**

- **UI thread**: الواجهة الزجاجية والأذونات؛ تُرسل أوامرها للمشهد عبر `glView.queueEvent { … }`،
  وتدير دورة حياة `ArCoreSession` (`prepare` / `resume` / `pause` / `close`).
- **GL thread**: `session.update()`، ثم كل شيء آخر — الإيماءات والفيزياء والرسم — في حلقة واحدة متسقة
  زمنياً. يطلب صورة الكاميرا CPU بصورة غير معرقلة (`acquireCameraImage`) ويسلّمها للمتتبّع دون انتظار
  نتيجة الاستدلال.
- **MediaPipe threads**: التحويل YUV→RGBA والاستدلال غير المتزامن `detectAsync`، ثم `ResultListener`
  الذي ينشر `HandFrame`.
- **ARCore threads**: تتبّع الحركة وكشف الأسطح يعملان داخلياً في ARCore؛ الكاميرا مملوكة له بالكامل
  (لا توجد CameraX).

**لماذا نرسم الكاميرا داخل GL؟** لأن ARCore يعطي الكاميرا كنسيج خارجي (OES texture) يُرسم داخل حلقة GL،
فتصبح الكاميرا والمجسّمات في نفس المخزن اللوني، ويمكن دمج الـ Bloom بشكل صحيح فوق صورة الكاميرا، وتبقى
عناصر Android العادية (الأزرار الزجاجية) فوق `GLSurfaceView` دون أي مشاكل ترتيب طبقات.

---

### 4.1 النواة الأصلية (Android NDK / C++17)

المسار الحسابي الساخن — الفيزياء، توليد شبكة المكعب، وتحويل صورة الكاميرا YUV→RGBA — مكتوب بـ C++
ويُترجم إلى `libhandar_native.so` عبر CMake (NDK r27). يبقى كل ما يعتمد على Android أو على الآلة الحالية
(ARCore، MediaPipe، الإيماءات، الواجهة، OpenGL) في Kotlin.

| الملف | الدور |
|---|---|
| `cpp/handar_physics.cpp` | خطوة الفيزياء لكل المكعبات: تصادمات كروية مع تصحيح موضعي ونبضات، تخميد خطي/زاوي، حدود عالم، تكامل الكواتيرنيون (الجاذبية والأرضية مُعطَّلتان في وضع AR) |
| `cpp/handar_mesh.cpp` | توليد Superellipsoid (32×56 قطاعاً = 1881 رأساً، 10752 مثلثاً) بمواضع + نواظم + إحداثيات نسيج |
| `cpp/handar_yuv.cpp` | تحويل إطار `YUV_420_888` (BT.601 محدود المدى) إلى `RGBA8888` بالصيغة الصحيحة (clamping، ودعم `pixelStride` 1 أو 2) |
| `cpp/jni_bridge.cpp` | ثلاث دوال فقط: `nativePhysicsStep` و`nativeFillCubeMesh` و`nativeYuvToRgba` |
| `cpp/handar_math.h` | `Vec3`/`Quat` مساعدة (inline، بلا تخصيص ذاكرة) |
| `nativecore/NativeCore.kt` | `System.loadLibrary("handar_native")` + الدوال `external` + الثوابت المشتركة |

**كيف تُمرَّر البيانات؟** المكعبات كلها في مخزن واحد من `float` (16 قيمة لكل مكعب):

```
px py pz | vx vy vz | wx wy wz | qx qy qz qw | half radius | flags
```

`PhysicsSolver.pack()` يملأ المخزن (استدعاء JNI واحد لكل إطار، بلا تخصيص ذاكرة جديدة)،
و`unpack()` يعيد الكتابة إلى كائنات `CubeObject`. قيمة `flags` تحمل الحالة: `1` = ممسوك بيد
(لا يُكامل لكنه يصطدم كجسم ثابت)، `2` = يموت أو ما زال يظهر (يُستثنى كلياً)، ويُمرَّر فهرس المكعب
الممسوك أيضاً كوسيط منفصل. معاملات الضبط (الجاذبية، الارتداد، التخميد…) تُمرَّر من `AppConfig` في
مصفوفة من 10 قيم، فيبقى `AppConfig` المصدر الوحيد للحقيقة. التطبيق يستخدم `PhysicsSolver.forAr()`
الذي يقرأ قيم `AR_*` (بلا جاذبية، تخميد قوي) بينما تبقى القيم القديمة للاختبارات والمرجع.

**البديل Kotlin والتحقق من التطابق.** على JVM العادي (اختبارات الوحدة) لا يوجد `.so`، لذلك
`NativeCore.available == false` ويعمل البديل Kotlin (`PhysicsSolver.stepKotlin` و`CubeMesh.fillKotlin`)
الذي يطابق C++ حساباً بحساب. التطابق ليس وعداً بل مُختبَر:

1. `app/src/test/resources/physics_golden.txt` يحوي 8 مكعبات (ممسوك، ميت، قيد الظهور، متصادم،
   خارج الحدود) بعد 240 خطوة زمنية، مع لقطات عند الخطوات 15/45/90/150/240 — مُولَّدة من البديل Kotlin.
2. `app/src/test/resources/mesh_golden.txt` يحوي أبعاد الشبكة + مجموع تحقّقي للفهارس + 12 رأساً و24 فهرساً.
3. `cpp/tests/host_test.cpp` يُترجم نفس ملفات C++ بمترجم الحاسوب (`g++ -O2`) ويقارنها بالقيم الذهبية:
   النتيجة الحالية **أقصى فرق = 0** على 240 خطوة (تطابق بتّي)، والشبكة مطابقة تماماً.
4. `NativeParityTest` (JUnit) يقارن البديل Kotlin بنفس الملفات، فيُثبَّت الطرفان على مرجع واحد.
5. `YuvConverterTest` و`host_test` يتحققان من نفس متجه YUV المرجعي (8 بكسلات) في C++ وKotlin.

```bash
# على الحاسوب، بدون NDK:
app/src/main/cpp/tests/run_host_test.sh
#   physics: 240 steps, 8 cubes, 5 checkpoints, max |native-expected| = 0
#   mesh: 1881 vertices, 10752 indices, checksum 911427343 ...
#   yuv: 8 pixels match the reference vector
#   all native checks passed
```

**حجم التكلفة:** كل نسخة من `libhandar_native.so` بين 8 و14 كيلوبايت لكل معمارية (أربع معماريات
في الـ APK)، والترجمة تتم تلقائياً ضمن `./gradlew assembleDebug` عبر
`externalNativeBuild { cmake { … } }` في `app/build.gradle.kts`.

> ملاحظة: تُبنى المكتبة بـ `-O2` حتى في نسخة debug (لأن الفيزياء هي سبب وجودها)، وبدون
> `-ffast-math` عن قصد كي يبقى التطابق مع Kotlin بتّياً.

---

## 5. كيف تُحسب الإيماءات؟

### 5.1 من الصورة إلى الشاشة

صورة الكاميرا تأتي من ARCore بدقة العرض (display geometry)، وليست ثابتة النسبة. ARCore يوفّر التحويل
الدقيق بين إحداثيات الصورة وإحداثيات العرض عبر `Frame.transformCoordinates2d`، فنأخذ ثلاث نقاط مسبار
`(0,0) (1,0) (0,1)` من `IMAGE_NORMALIZED` إلى `VIEW_NORMALIZED` ونستنتج منها تحويلاً تآلفياً (affine)
يُطبَّق على كل نقطة من نقاط MediaPipe:

```
u = a0 + a1·x + a2·y        v = b0 + b1·x + b2·y
```

نفس التحويل يُستخدم في رسم خلفية ARCore، لذا يبقى المؤشر ملتصقاً بالإصبع مهما كان الاقتصاص (Center-crop)
أو نسبة الشاشة. أما زاوية دوران صورة MediaPipe فتُستنتج من مكان سقوط الركن العلوي الأيسر للصورة الخام في
العرض (`0°/90°/180°/270°`)، ويُعكَس الدوران قبل تطبيق الـ affine (`HandScreenMapper`).

### 5.2 من الشاشة إلى العالم

`WorldCamera` هو جسر المشهد إلى ARCore: في كل إطار تُحمَّل فيه مصفوفة `view` (world→camera) ومصفوفة
`projection` (camera→clip) من `frame.camera` (بمدى `AR_NEAR=0.05m` و`AR_FAR=60m`)، ثم تُحسب منهما
موضع الكاميرا واتجاهاتها (`right/up/forward/orientation`) و`viewProjection`. وحدة العالم هي **المتر**،
و`+Y` إلى الأعلى، والكاميرا تنظر نحو `-Z` المحلي — نفس اصطلاح ARCore.

| العملية | الدالة |
|---|---|
| نقطة على مسافة `d` من الكاميرا تحت البكسل | `rayPoint(u, v, d)` |
| شعاع كامل (أصل + اتجاه مُعيَّر) | `screenToRay(u, v)` |
| تقاطع الشعاع مع مستوى يواجه الكاميرا | `rayPlaneHit(u, v, planePoint, planeNormal)` |
| إسقاط نقطة عالم إلى الشاشة | `project(p)` |
| بعد المكعب عن الكاميرا على المحور الأمامي | `forwardDistance(p)` |

**الاختيار (Pick)** يتم بإسقاط مركز المكعب على الشاشة عبر `viewProjection` وقياس المسافة المعيارية عن
المؤشر (`normalizedRadius`)، لا بمستوى ثابت في فضاء الكاميرا. و**الوضع على سطح حقيقي** يتم بـ
`Frame.hitTest(x, y)`: يُقبل أول تصادم مع `Plane` متتبَّع و`isPoseInPolygon` صحيح، ثم يُرفع المكعب نصف
حجمه على امتداد نواظم السطح.

### 5.3 قراءة اليد (HandRuntime)

| القيمة | الحساب |
|---|---|
| `handSize` | المسافة `0 → 9` (الرسغ إلى قاعدة الوسطى) بإحداثيات متساوية القياس، مع EMA |
| `pinchRatio` | المسافة ثلاثية الأبعاد `4 ↔ 8` ÷ `handSize` (EMA) |
| `pinching` | `ratio < 0.42` للبدء و `> 0.62` للانتهاء، وليس قبضة، مع تثبيت إطارين |
| `isFist` | أصابع السبابة/الوسطى/البنصر/الخنصر كلها منثنية (`dist(tip,wrist) < dist(pip,wrist)·1.12`) |
| `isOpen` | كل الأصابع ممدودة و `pinchRatio > 0.9` |
| `depth` | `0.085 / (2 · handSize · tan(FOV/2))` — حجم اليد الظاهر يقدّر بعدها عن الكاميرا |
| `orient` | إطار راحة اليد من المتجهات `(رسغ→وسطى)` و `(سبابة MCP→خنصر MCP)` ثم كواتيرنيون مع تنعيم Slerp |
| `cursorU/V` | نقطة السبابة (8) على الشاشة — لرسم المؤشر |
| `pinchU/V` | منتصف `4` و `8` — نقطة التأشير الفعلية للاختيار والتحريك |

### 5.4 آلة الحالات

- **IDLE**: كل يد تقرص → إن وُجد مكعب قريب تُبدأ عملية إمساك (أو إمساك بيدين)، وإلا تُسلّح اليد لإنشاء مكعب
  (`createArmed`). عند فتح الأصابع ينشأ المكعب تحت المؤشر: **فوق السطح الحقيقي** إن أعاد `hitTest` تصادماً
  مع سطح متتبَّع، وإلا على شعاع المؤشر على عمق `SPAWN_DEPTH = 1.15m` أمام الكاميرا.
- **GRAB_ONE**: الهدف = تقاطع شعاع المؤشر مع مستوى يواجه الكاميرا عند عمق المكعب + إزاحة الإمساك، مع إزاحة
  عمق إضافية: `depthDelta = (handDepth − startHandDepth) · 2.6` → دفع اليد نحو الكاميرا يزيد المسافة
  (المكعب يبتعد). المدى محدود بـ `AR_MIN_DIST = 0.30m` و`AR_MAX_DIST = 4.5m`.
  الدوران = `qRel · startCubeQuat` حيث `qRel` فرق اتجاه اليد **محوَّلاً إلى محاور الكاميرا الحالية**
  (`camQ · qRel · camQ⁻¹`)، فيدور المكعب حول محور النظر أياً كان اتجاه الهاتف. السرعة الزاوية تُقدَّر من
  مشتقة `qRel`، وعند الإفلات تُنقل السرعة الخطية والزاوية إلى الجسم (مع دفعة إضافية للدفع الأمامي).
- **GRAB_TWO**: إذا قرصت اليد الثانية قرب المكعب تُحسب المسافة بين نقطتي القرصة،
  `scale = startScale · dist / startDist`، والموضع يتبع منتصف اليدين على مستوى يواجه الكاميرا. عند رفع إحدى
  اليدين تعود الأخرى تلقائياً إلى `GRAB_ONE`.
- **FIST DELETE**: قبضة مستمرة `1.0s` مع مكعب محدّد → حذف بتلاشٍ متقلّص (`DIE_DURATION`).
- **HUD POSE**: كفّان مفتوحتان ومتباعدتان `1.2s` → تبديل ظهور الواجهة.

### 5.5 الفيزياء

- تكامل أويلر شبه الضمني بخطوة `dt` مقيدة بـ 50ms. التطبيق يستخدم `PhysicsSolver.forAr()`:
  **بلا جاذبية وبلا أرضية** (`AR_GRAVITY = 0`، `AR_GROUND_Y = -1000`)، فالمكعب يبقى حيث وُضع في الغرفة.
- تخميد قوي (`AR_LINEAR_DAMPING = 4.5`، `AR_ANGULAR_DAMPING = 3.0`) يجعل المكعب المرمي ينزلق قليلاً ثم
  يتوقف خلال ثانية تقريباً بدل أن يهرب من الغرفة.
- تصادمات المكعبات تقريب كروي (`r = 0.58 · edge`) مع تصحيح موضعي ودفع نبضي؛ المكعب الممسوك كتلة لا نهائية
  يدفع غيره ولا يتأثر.
- حدود العالم في وضع AR بعيدة (`±1000m`) حتى لا تُقصّ المكعبات داخل غرفة، و`spawnT < 1` يوقف الفيزياء
  أثناء حركة الظهور.
- القيم القديمة (`GRAVITY`، `GROUND_Y`، `WORLD_*`) باقية لأن اختبارات التطابق الذهبية بُنيَت عليها.

---

## 6. المؤثرات البصرية

- **المكعب**: Superellipsoid (أسّ `ε = 0.22`) يُولَّد إجرائياً بـ 32×56 قطعة، فيبدو مكعباً بحواف مشطوفة
  ناعمة تلتقط اللمعات.
- **الإضاءة**: نصف كروية (سماء/أرض) + ضوء رئيسي دافئ + تعبئة باردة + ارتداد من الأرض، مع لمعان Blinn-Phong
  (أسّان 110 و16)، وحافة Fresnel.
- **التحديد**: توهّج انبعاثي نابض + **Bloom حقيقي**: يُرسم المكعب المحدَّد/المولود في FBO بنصف الدقة،
  ثم ضبابية غاوسية 9 نقاط أفقياً وعمودياً، ثم دمج جمعي فوق المشهد.
- **الأسطح الحقيقية**: كل `Plane` متتبَّع يُرسم كمضلّع شبه شفاف بلون سماوي خفيف وحدود ناعمة
  (مزج مفعّل، بلا كتابة عمق) بعد خلفية الكاميرا وقبل المكعبات — فيظهر المكان الذي سيسقط عليه المكعب.
- **الحركة**: `easeOutBack` للظهور مع دوران، Slerp للإمساك، تلاشٍ تربيعي للحذف، ومؤشرات HUD متحركة.

---

## 7. الأداء

- **لا تجميد للكاميرا**: الرسم لا ينتظر تتبّع اليد؛ تُطلب صورة CPU من ARCore (`acquireCameraImage`) دون
  تعطيل، والاستدلال `LIVE_STREAM` غير متزامن، والنتيجة تُنشر عبر `HandFrame` عند جهوزها.
- **تقييد المعدل**: إرسال إطار إلى MediaPipe كل `41ms` (24fps) افتراضياً و`66ms` (15fps) في الوضع الاقتصادي.
- **تقليل البيانات**: تُحلَّل صورة ARCore بدقتها الأصلية (عادةً 640×480 أو 1280×720) دون أي نسخة وسيطة من
  `ImageProxy`؛ تحويل YUV→RGBA يجري في C++ مباشرة على مخزن مباشر، ثم يُنسخ إلى `Bitmap` واحد يُعاد
  استخدامه ويُمرَّر إلى MediaPipe. الإطارات الفائضة عن المعدل تُغلق فوراً دون تحويل.
- **إدارة تكيفية**: إذا هبط متوسط FPS تحت 26 لثلاث نوافذ (0.5s) يُطفأ الـ Bloom وتُخفَّض سرعة التتبّع،
  ويعود تلقائياً عند تجاوز 42 FPS.
- **نواة أصلية**: خطوة الفيزياء لكل المكعبات (حتى 16 مكعباً = 120 زوجاً)، توليد الشبكة (1881 رأساً)،
  وتحويل YUV→RGBA (640×480 = 307200 بكسل لكل إطار) تجري في C++؛ نداء JNI واحد لكل عملية، بلا تخصيص
  ذاكرة، والدوال المثلثية/الأسية تُحسب مرة واحدة خارج الحلقة.
- **ذاكرة**: `HandFrame`/`HudSnapshot` كائنات صغيرة تُستبدل كل إطار (بدون تجميع)، والمخازن المؤقتة للـ GL
  تُنشأ مرة واحدة، والـ Bloom بنصف الدقة.
- **محاولة GPU أولاً** لـ MediaPipe مع رجوع تلقائي إلى CPU عند الفشل.
- الأجهزة المتوسطة/الضعيفة: عدّل `ANALYSIS_FPS_NORMAL` و`MAX_HANDS` و`FOV` في `AppConfig` إن لزم.

---

## 8. الاختبارات

```bash
./gradlew testDebugUnitTest
```

26 اختباراً تشغّل `SceneController` فعلياً بإحداثيات يد صناعية (نفس تنسيق MediaPipe) وكاميرا AR
بمواضع ودوران صناعيين، وتتحقق من:

| الاختبار | يتحقق من |
|---|---|
| `pinchOnEmptySpaceThenOpen_spawnsCubeAtPointer` | القرصة ثم الفتح تنشئ مكعباً تحت المؤشر وعلى العمق الصحيح |
| `grabMoveAndRelease_carriesCubeThenLeavesItAnchoredInTheWorld` | التحويم يحدّد، القرصة تمسك، التحريك يتبع اليد، والإفلات يترك المكعب مثبّتاً في مكانه (بلا جاذبية) |
| `twoHandsSpreadingApart_scalesCubeProportionally` | مضاعفة المسافة = مضاعفة الحجم، تنصيفها = تنصيف الحجم، والثبات بعد الإفلات |
| `secondHandJoiningGrab_enablesScaling_andLeavingItKeepsSingleHandGrab` | انضمام اليد الثانية لعملية إمساك قائمة ثم مغادرتها |
| `pushingHandTowardCamera_movesCubeAway_pullingBringsItCloser` | الدفع للأمام يبعد المكعب، السحب يقربه، والرمي يستمر بعد الإفلات |
| `rotatingHandWhileGrabbing_rotatesCubeInTheSameVisualDirection` | دوران اليد 30° يدوّر المكعب 30° في الاتجاه البصري الصحيح |
| `fistHold_deletesOnlyTheSelectedCubeAfterOneSecond` | القبضة القصيرة لا تحذف، والثانية الكاملة تحذف المحدَّد فقط |
| `resetScene_removesAllCubesAndClearsSelection` / `pinchOnEmptySpaceAfterReset_createsNewCubeAgain` | إعادة الضبط |
| `bothOpenPalmsHeldApart_requestsHudToggle` | إيماءة إخفاء/إظهار الواجهة (مرة واحدة لكل مرة) |
| `cameraMoves_cubeStaysAnchoredInTheWorld` | تحريك الكاميرا 1.5م يميناً لا يحرّك المكعب: إسقاطه على الشاشة ينزاح بالمقدار المتوقع فقط |
| `spawnCubeOnRealSurface_placesCubeOnTheSurface` | وجود سطح حقيقي تحت المؤشر يضع المكعب فوقه (نصف حجمه على امتداد الناظم) بدل العمق الافتراضي |
| `grabWithMovedCamera_followsTheHandRayInWorldSpace` | مع كاميرا مُزاحة، يتبع المكعب شعاع القرصة في فضاء العالم لا مستوى الكاميرا القديم |
| `handRotationWithRotatedCamera_rotatesAboutTheViewAxis` | دوران اليد مع كاميرا مائلة يدوّر المكعب حول محور النظر الحالي بالاتجاه البصري الصحيح |
| `MathTest` (9) | رحلة الشاشة↔العالم، الأشعة، نصف القطر، الكواتيرنيونات، Slerp، التكامل |
| `NativeParityTest` (2) | البديل Kotlin للفيزياء والشبكة يطابق القيم الذهبية التي يجتازها C++ في `host_test` |
| `YuvConverterTest` (1) | تحويل YUV_420_888→RGBA (بما فيه `pixelStride=2`) يطابق المتجه المرجعي في C++ |

> الاختبارات لا تحتاج جهازاً ولا ARCore؛ تعمل على JVM بكاميرا افتراضية (`WorldCamera.setDefault`).
> (استُخدمت `unitTests.isReturnDefaultValues = true` لأن `android.graphics.Color` فقط هو ما يعتمد على
> Android في منطق المشهد.)
> اختبار النواة الأصلية على الحاسوب (`cpp/tests/run_host_test.sh`) يحتاج `g++` أو `clang++` فقط، ويُشغَّل
> يدوياً لأنه لا يعتمد على Gradle — راجع القسم 4.1.

---

## 9. أهم قيم الضبط (`core/AppConfig.kt`)

| القيمة | الافتراضي | الأثر |
|---|---|---|
| `DEFAULT_CUBE_EDGE` | `0.24` | حجم المكعب الافتراضي (متر) |
| `SPAWN_DEPTH` | `1.15` | بُعد نقطة الإنشاء الافتراضية عندما لا يوجد سطح حقيقي تحت المؤشر (متر) |
| `AR_MIN_DIST / AR_MAX_DIST` | `0.30 / 4.5` | أقرب/أبعد مسافة يمكن دفع المكعب الممسوك إليها (متر) |
| `AR_GRAVITY` | `0.0` | جاذبية وضع AR (صفر = المكعب يبقى في مكانه) |
| `AR_LINEAR_DAMPING / AR_ANGULAR_DAMPING` | `4.5 / 3.0` | تخميد قوي يوقف المكعب المرمي خلال ثانية تقريباً |
| `AR_NEAR / AR_FAR` | `0.05 / 60` | مستويا القص لمصفوفة إسقاط ARCore (متر) |
| `GROUND_Y` / `GRAVITY` / `WORLD_*` | `-0.45` / `-6.0` / … | قيم وضع ما قبل ARCore، باقية لاختبارات التطابق الذهبية |
| `FOV_Y_DEG` | `62°` | مجال رؤية الكاميرا الافتراضية (قبل وصول أول إطار ARCore وللاختبارات) |
| `PINCH_ON / PINCH_OFF` | `0.42 / 0.62` | حساسية القرصة (قلّلها إذا كانت القرصة صعبة) |
| `DEPTH_PUSH_GAIN` | `2.6` | قوة استجابة الدفع/السحب في العمق |
| `FIST_HOLD_SECONDS` | `1.0` | مدة القبضة للحذف |
| `MAX_CUBES` | `16` | الحد الأقصى للمكعبات (يُستبدل الأقدم عند التجاوز) |
| `ANALYSIS_FPS_NORMAL / LOW_POWER` | `24 / 15` | معدل تتبّع اليد |
| `HAND_SPAN_METERS` | `0.085` | طول الرسغ→قاعدة الوسطى (م) المستخدم لتقدير العمق |
| `PALETTE` | 6 ألوان | ألوان المكعبات الجديدة |

---

## 10. استكشاف الأخطاء

| المشكلة | السبب / الحل |
|---|---|
| شاشة داكنة بلا كاميرا | امنح إذن الكاميرا من البطاقة الظاهرة أو من إعدادات النظام ثم عُد للتطبيق |
| بطاقة «ARCore required» | ثبّت/حدّث **Google Play Services for AR** من Play Store ثم اضغط **Retry** (أو أعد فتح التطبيق) |
| «Hand tracking unavailable» | فشل تحميل النموذج — تأكد من وجود `app/src/main/assets/hand_landmarker.task` (مضغوط `noCompress`) |
| الكاميرا تعمل لكن لا مؤشر | أبقِ اليد كاملة داخل الإطار على بُعد 25–50 سم، بإضاءة جيدة، والكفّ مواجهاً للكاميرا |
| المؤشر يبتعد عن الإصبع | التحويل يُشتق من ARCore لكل إطار؛ تأكد من عدم تجاوز `transformCoordinates2d` (نقاط المسبار) وأن `handMappingDirty` يُحدَّث عند تغيّر الهندسة |
| لا تظهر أسطح ولا يمكن الوضع عليها | حرّك الهاتف ببطء يميناً/يساراً وأنزل الكاميرا قليلاً لتمسح الأرضية/الطاولة؛ الأسطح تحتاج نسيجاً وإضاءة كافيين. يمكن دائماً الوضع في الهواء على عمق 1.15م |
| المكعب «يطفو» أو ينزاح عند تحريك الهاتف | مؤشر على أن ARCore فقد التتبّع (حركة سريعة أو سطح بلا تفاصيل)؛ عُد إلى حركة بطيئة وستستعيد الجلسة التتبّع تلقائياً |
| بطء / حرارة | يُفعّل الوضع الاقتصادي تلقائياً؛ يمكن خفض `ANALYSIS_FPS_NORMAL` أو `MAX_HANDS = 1` |
| الجهاز لا يفتح التطبيق | يتطلب OpenGL ES 3.0 وARCore (كلاهما معلن في `uses-feature`) |
| المحاكي | غير مدعوم (لا تتبّع حركة ARCore ولا مكتبة MediaPipe x86_64 ولا كاميرا حقيقية) |
| بعد إخفاء الواجهة لا تعود | استخدم إيماءة الكفّين المفتوحتين والمتباعدتين لثانية |
| فشل البناء: `NDK not configured` / `CMake … not found` | ثبّت `ndk;27.0.12077973` و`cmake;3.22.1` من SDK Manager (أو `sdkmanager` كما في القسم 3) |

---

## 11. حدود معروفة وأفكار تطوير

- **كشف الأسطح محدود بطبيعته**: ARCore يحتاج نسيجاً وإضاءة وحركة؛ الأسطح اللامعة أو البيضاء أو المظلمة
  قد تتأخر في الظهور. الوضع في الهواء (على شعاع المؤشر) متاح دائماً كبديل.
- **العمق معطّل** (`DepthMode.DISABLED`): المكعبات تُثبَّت على الأسطح المكتشفة أو على عمق تقديري من حجم
  اليد، وليست أجساماً ممسوحة؛ لا توجد ظلال حقيقية ولا إطباق على العوائق.
- **الإضاءة تقديرية وثابتة**: إضاءة المشهد من `CubeRenderer` (نصف كروية + 3 مصادر) ولا تتأثر بإضاءة الغرفة
  الفعلية بعد (تقدير الإضاءة مفعّل في إعدادات ARCore لكنه غير مستخدم في التظليل بعد).
- اتجاه الشاشة عمودي (Portrait) لضمان ثبات تحويل الإحداثيات وزوايا دوران الصورة.
- `z` من MediaPipe ضجيجه أعلى من `x/y`، لذا دوران اليد يمر بتنعيم Slerp ويُتجاهل القفز > 1 راديان.
- أفكار: استخدام Depth API للإطباق الحقيقي والظلال، ربط الإضاءة بتقدير ARCore، تثبيت (Cloud Anchors)
  لمشاركة المشهد، تسجيل/تصدير، أصوات تفاعلية، كائنات إضافية (كرات/أهرامات)، ودجت خصائص موسّع.

---

## 12. الاعتمادات

- [MediaPipe Tasks Vision](https://developers.google.com/mediapipe) — Apache 2.0، نموذج `hand_landmarker` (float16).
- [ARCore](https://developers.google.com/ar) — Google، Apache 2.0 (يتطلب تثبيت «Google Play Services for AR» على الجهاز).
- [Kotlin](https://kotlinlang.org) / Gradle / Android Gradle Plugin.

> أذونات التطبيق: **الكاميرا فقط**. لا إنترنت ولا تخزين ولا موقع.
