# HandAR — Hand-Controlled Mixed Reality (AR)

تطبيق **واقع معزز تفاعلي** لنظام Android يحاكي تجربة *Apple Vision Pro*: الكاميرا الخلفية تملأ الشاشة،
وتتبّع اليد يعمل بالذكاء الاصطناعي في الزمن الحقيقي (MediaPipe Hand Landmarker)، والمجسّمات ثلاثية
الأبعاد تُرسم فوق صورة الكاميرا بمحرّك OpenGL ES 3.0 مع إضاءة وظلال وتوهّج (Bloom)، وواجهة زجاجية
شفافة (Glassmorphism). كل التحكم يتم بالإيماءات — يمكنك إخفاء الواجهة والاستمرار بالإيماءات فقط.

> **المشروع كامل وقابل للتشغيل**: كاميرا حقيقية + تتبّع يد حقيقي + فيزياء + مؤثرات بصرية + اختبارات وحدة،
> وليس نموذجاً ثابتاً. نواة الفيزياء وتوليد المجسّم مكتوبة بـ **C++ عبر Android NDK** (`libhandar_native.so`)،
> مع بديل Kotlin مطابق تماماً. ملفّات APK المبنية مرفقة بصفحة **Releases** في المستودع (ونسخ محلية في `dist/`).

---

## 1. نظرة سريعة

| العنصر | التقنية |
|---|---|
| اللغة | **Kotlin** (Gradle Kotlin DSL) |
| الكاميرا | **CameraX** 1.4.2 (`Preview` + `ImageAnalysis`) |
| تتبّع اليد | **MediaPipe Tasks Vision** 0.10.21 — `HandLandmarker` (21 نقطة × يدين، `LIVE_STREAM`) |
| الرسوم ثلاثية الأبعاد | **OpenGL ES 3.0** عبر `GLSurfaceView` (مشروع GLSL 300 es) |
| الفيزياء | نواة **C++17** أصلية (`libhandar_native.so`) عبر JNI: جاذبية، ارتداد، تصادمات كروية، احتكاك، دوران بالكواتيرنيون — مع بديل Kotlin مطابق |
| النواة الأصلية | **Android NDK** r27 + CMake 3.22.1 — توليد شبكة المكعب + خطوة الفيزياء لكل المكعبات بنداء JNI واحد |
| المؤثرات | Superellipsoid cubes، إضاءة نصف كروية + 3 مصادر، Fresnel rim، ظلال تلامس ناعمة، **Bloom** بنصف الدقة |
| الواجهة | Glassmorphism مرسوم بالكانفاس (أزرار، لوحة خصائص، HUD للمؤشر) |
| الحد الأدنى | Android 8.0 (API 26) + OpenGL ES 3.0 + كاميرا خلفية |
| الاتصال | يعمل **أوفلاين بالكامل** (تمت إزالة أذونات الشبكة التي تضيفها المكتبة) |

---

## 2. الإيماءات (Hand Gestures)

| الإيماءة | النتيجة |
|---|---|
| **قرصة ثم فتح** (إبهام + سبابة) في فراغ | إنشاء مكعب ثلاثي الأبعاد أمام اليد مع Spawn Animation (تكبير مع ارتداد + دوران) |
| **قرصة على مكعب + تحريك اليد** | إمساك المكعب وتحريكه على مستوى الكاميرا (اتجاه + عمق) |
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
- المكعبات تسقط وتستقر على أرضية غير مرئية (يظهر ظلّها فقط)، وتتصادم مع بعضها.
- إذا أردت إعادة تشغيل التحكم بالإيماءات فقط: اضغط **Hide UI** أو استخدم إيماءة الكفّين المفتوحتين.

---

## 3. البناء والتشغيل

### المتطلبات

- **Android Studio** (Ladybug 2024.2 أو أحدث) مع JDK 17 (مضمّن مع الاستوديو).
  الاستوديو يقترح تلقائياً تثبيت **NDK 27.0.12077973** و**CMake 3.22.1** عند أول Sync (يُثبَّتان من
  SDK Manager ← SDK Tools ← NDK (Side by side) / CMake).
- هاتف Android حقيقي **API 26+** يدعم OpenGL ES 3.0 وكاميرا خلفية.
  (المحاكي غير مُوصى به: MediaPipe لا يوفّر مكتبة `x86_64`، وتتبّع اليد يحتاج كاميرا حقيقية.)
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
./gradlew testDebugUnitTest      # تشغيل اختبارات الوحدة (19 اختباراً)
./gradlew lintDebug              # فحص Lint

# اختبار النواة الأصلية على الحاسوب (بدون NDK، بمترجم g++/clang++):
app/src/main/cpp/tests/run_host_test.sh
```

- ناتج البناء: `app/build/outputs/apk/debug/app-debug.apk` (و`app-release.apk` لنسخة release)
- نسخ جاهزة للتثبيت المباشر: `dist/HandAR-1.0.0.apk` (release موقّعة) و`dist/HandAR-debug.apk` —
  وهي نفسها المرفقة في صفحة **Releases** على GitHub
  ```bash
  adb install -r dist/HandAR-1.0.0.apk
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
├── dist/HandAR-1.0.0.apk / HandAR-debug.apk       # APK جاهز (release / debug)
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
        │   │   ├── jni_bridge.cpp                 # واجهة JNI (نداءان فقط)
        │   │   └── tests/
        │   │       ├── host_test.cpp              # مقارنة النواة مع القيم الذهبية
        │   │       └── run_host_test.sh           # g++ -O2 → تشغيل الاختبار
        │   └── java/com/handart/ar/
        │       ├── MainActivity.kt                # تجميع الواجهة + دورة حياة الكاميرا
        │       ├── core/
        │       │   ├── AppConfig.kt               # كل قيم الضبط في مكان واحد
        │       │   ├── Vec3.kt / Quat.kt          # رياضيات ثلاثية الأبعاد
        │       │   └── ViewMapper.kt              # صورة ↔ شاشة ↔ عالم
        │       ├── nativecore/NativeCore.kt       # جسر JNI (loadLibrary + external funs)
        │       ├── camera/CameraController.kt     # CameraX (Preview + Analysis)
        │       ├── tracking/
        │       │   ├── HandLandmark.kt            # فهارس النقاط الـ21
        │       │   ├── HandFrame.kt               # لقطة نتائج ثابتة (immutable)
        │       │   └── HandTrackingEngine.kt      # MediaPipe HandLandmarker
        │       ├── scene/
        │       │   ├── CubeObject.kt              # حالة كل مكعب
        │       │   ├── PhysicsSolver.kt           # مسار أصلي (JNI) + بديل Kotlin مرجعي
        │       │   └── SceneController.kt         # الإيماءات + HUD
        │       ├── render/
        │       │   ├── ArRenderer.kt              # حلقة الرسم + الإدارة التكيفية للأداء
        │       │   ├── CameraBackgroundRenderer.kt# خلفية الكاميرا (OES texture)
        │       │   ├── CubeMesh.kt                # شبكة المكعب (أصلي، وبديل Kotlin)
        │       │   ├── CubeRenderer.kt            # برنامج الإضاءة + وضع Emissive
        │       │   ├── ShadowRenderer.kt          # ظلال التلامس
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
            │   ├── SceneControllerTest.kt         # محاكاة إيماءات كاملة (10 اختبارات)
            │   ├── MathTest.kt                    # إسقاط/كواتيرنيون/تكامل (7 اختبارات)
            │   └── NativeParityTest.kt            # تطابق البديل Kotlin مع القيم الذهبية (2)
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
  CameraX       │   Preview (OES)                          ImageAnalysis (RGBA 640×480, 4:3)
  ──────────────┼───────────────────────────┐                     │  (analysis thread)
                ▼                           ▼                     ▼
  CameraBackgroundRenderer            (GL thread)        HandTrackingEngine
  quad بملء الشاشة + Center-crop                         MediaPipe LIVE_STREAM (GPU→CPU fallback)
                │                                              │  HandFrame (volatile)
                │                                              ▼
                │                              SceneController.update(dt, frame)
                │                              ├─ HandRuntime: Pinch/Fist/Open، عمق، اتجاه ثلاثي الأبعاد
                │                              ├─ آلة حالات: Grab / Two-hand / Delete / HUD pose
                │                              ├─ PhysicsSolver.step ──JNI──► libhandar_native.so (C++17)
                │                              └─ HudSnapshot (30 Hz)
                ▼                                              │
        ArRenderer.onDrawFrame ◄───────────────────────────────┘
        ├─ 1) CameraBackgroundRenderer.draw   (خلفية + مسح العمق)
        ├─ 2) ShadowRenderer                  (ظلال ناعمة)
        ├─ 3) CubeRenderer.drawCube           (إضاءة + Fresnel + تحديد)
        └─ 4) GlowRenderer                    (Bloom لنصف الدقة + دمج جمعي)
```

**الخيوط (Threads)**

- **UI thread**: الواجهة الزجاجية والأذونات؛ تُرسل أوامرها للمشهد عبر `glView.queueEvent { … }`.
- **Analysis thread**: `ImageAnalysis` → `HandTrackingEngine.submit()` (تحويل الصورة، تدويرها، وتقييد المعدل).
- **MediaPipe threads**: الاستدلال غير المتزامن `detectAsync` ثم استدعاء `ResultListener` الذي ينشر `HandFrame`.
- **GL thread**: كل شيء آخر — الإيماءات والفيزياء والرسم — في حلقة واحدة متسقة زمنياً. لا يوجد أي انتظار
  للكاميرا أو للاستدلال داخل حلقة الرسم.

**لماذا نرسم الكاميرا داخل GL؟** لأن ذلك يجعل الكاميرا والمجسّمات في نفس المخزن اللوني، فيمكن دمج
الـ Bloom بشكل صحيح فوق صورة الكاميرا، وتبقى عناصر Android العادية (الأزرار الزجاجية) فوق `GLSurfaceView`
دون أي مشاكل ترتيب طبقات.

---

### 4.1 النواة الأصلية (Android NDK / C++17)

المسار الحسابي الساخن — الفيزياء وتوليد شبكة المكعب — مكتوب بـ C++ ويُترجم إلى `libhandar_native.so`
عبر CMake (NDK r27). يبقى كل ما يعتمد على Android أو على الآلة الحالية (الكاميرا، MediaPipe، الإيماءات،
الواجهة، OpenGL) في Kotlin.

| الملف | الدور |
|---|---|
| `cpp/handar_physics.cpp` | خطوة الفيزياء لكل المكعبات: جاذبية، ارتداد أرضي، احتكاك، حدود العالم، تكامل الكواتيرنيون، تصادمات كروية مع تصحيح موضعي ونبضات |
| `cpp/handar_mesh.cpp` | توليد Superellipsoid (32×56 قطاعاً = 1881 رأساً، 10752 مثلثاً) بمواضع + نواظم + إحداثيات نسيج |
| `cpp/jni_bridge.cpp` | واجهتان فقط: `nativePhysicsStep` و`nativeFillCubeMesh` |
| `cpp/handar_math.h` | `Vec3`/`Quat` مساعدة (inline، بلا تخصيص ذاكرة) |
| `nativecore/NativeCore.kt` | `System.loadLibrary("handar_native")` + الدوال `external` + الثوابت المشتركة |

**كيف تُمرَّر البيانات؟** المكعبات كلها في مخزن واحد من `float` (16 قيمة لكل مكعب):

```
px py pz | vx vy vz | wx wy wz | qx qy qz qw | half radius | flags
```

`PhysicsSolver.pack()` يملأ المخزن (استدعاء JNI واحد لكل إطار، بلا تخصيص ذاكرة جديدة)،
و`unpack()` يعيد الكتابة إلى كائنات `CubeObject`. قيمة `flags` تحمل الحالة: `1` = ممسوك بيد
(لا يُكامل لكنه يصطدم كجسم ثابت)، `2` = يموت أو ما زال يظهر (يُستثنى كلياً). معاملات الضبط
(الجاذبية، الارتداد، التخميد…) تُمرَّر من `AppConfig` في مصفوفة من 10 قيم، فيبقى `AppConfig`
المصدر الوحيد للحقيقة.

**البديل Kotlin والتحقق من التطابق.** على JVM العادي (اختبارات الوحدة) لا يوجد `.so`، لذلك
`NativeCore.available == false` ويعمل البديل Kotlin (`PhysicsSolver.stepKotlin` و`CubeMesh.fillKotlin`)
الذي يطابق C++ حساباً بحساب. التطابق ليس وعداً بل مُختبَر:

1. `app/src/test/resources/physics_golden.txt` يحوي 8 مكعبات (ممسوك، ميت، قيد الظهور، متصادم،
   خارج الحدود) بعد 240 خطوة زمنية، مع لقطات عند الخطوات 15/45/90/150/240 — مُولَّدة من البديل Kotlin.
2. `app/src/test/resources/mesh_golden.txt` يحوي أبعاد الشبكة + مجموع تحقّقي للفهارس + 12 رأساً و24 فهرساً.
3. `cpp/tests/host_test.cpp` يُترجم نفس ملفات C++ بمترجم الحاسوب (`g++ -O2`) ويقارنها بالقيم الذهبية:
   النتيجة الحالية **أقصى فرق = 0** على 240 خطوة (تطابق بتّي)، والشبكة مطابقة تماماً.
4. `NativeParityTest` (JUnit) يقارن البديل Kotlin بنفس الملفات، فيُثبَّت الطرفان على مرجع واحد.

```bash
# على الحاسوب، بدون NDK:
app/src/main/cpp/tests/run_host_test.sh
#   physics: 240 steps, 8 cubes, 5 checkpoints, max |native-expected| = 0
#   mesh: 1881 vertices, 10752 indices, checksum 911427343 ...
#   all native checks passed
```

**حجم التكلفة:** كل نسخة من `libhandar_native.so` بين 7 و12 كيلوبايت لكل معمارية (أربع معماريات
في الـ APK)، والترجمة تتم تلقائياً ضمن `./gradlew assembleDebug` عبر
`externalNativeBuild { cmake { … } }` في `app/build.gradle.kts`.

> ملاحظة: تُبنى المكتبة بـ `-O2` حتى في نسخة debug (لأن الفيزياء هي سبب وجودها)، وبدون
> `-ffast-math` عن قصد كي يبقى التطابق مع Kotlin بتّياً.

---

## 5. كيف تُحسب الإيماءات؟

### 5.1 من الصورة إلى الشاشة

معاينة الكاميرا تُعرض بأسلوب **Center-crop (cover)** لملء الشاشة، لذا تُطبَّق نفس نسبة الاقتصاص على
إحداثيات النقاط من MediaPipe:

```
fx = min(1, screenAspect / contentAspect)      fy = min(1, contentAspect / screenAspect)
screenU = 0.5 + (imageU - 0.5) / fx            screenV = 0.5 + (imageV - 0.5) / fy
```

`contentAspect` يُستنتج تلقائياً من مصفوفة تحويل `SurfaceTexture` (هل تدوّر الكاميرا المخزن 90° أم لا).
المعاينة والتحليل كلاهما بنسبة **4:3** لضمان تطابق مجال الرؤية، وبالتالي يبقى مؤشر السبابة ملتصقاً بالإصبع.

### 5.2 من الشاشة إلى العالم

كاميرا افتراضية بزاوية رأسية `FOV_Y = 62°` في نقطة الأصل تنظر نحو `-Z`:

```
halfH = depth · tan(FOV/2)        halfW = halfH · screenAspect
x = (2·screenU − 1)·halfW          y = (1 − 2·screenV)·halfH        z = −depth
```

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
  (`createArmed`). عند فتح الأصابع ينشأ المكعب في نقطة القرصة على عمق `SPAWN_DEPTH = 1.15`.
- **GRAB_ONE**: الهدف = تقاطع شعاع المؤشر مع مستوى عمق المكعب + إزاحة الإمساك، مع إزاحة عمق إضافية:
  `depthDelta = (handDepth − startHandDepth) · 2.6` → دفع اليد نحو الكاميرا يزيد المسافة (المكعب يبتعد).
  الدوران = `qRel · startCubeQuat` حيث `qRel` فرق اتجاه اليد (مع تحويل من إطار الصورة y-down إلى إطار العالم
  y-up: `(x,y,z,w) → (−x, y, −z, w)`). السرعة الزاوية تُقدَّر من مشتقة `qRel`.
  عند الإفلات تُنقل السرعة الخطية والزاوية إلى الجسم (مع دفعة إضافية للدفع الأمامي).
- **GRAB_TWO**: إذا قرصت اليد الثانية قرب المكعب تُحسب المسافة بين نقطتي القرصة،
  `scale = startScale · dist / startDist`، والموضع يتبع منتصف اليدين. عند رفع إحدى اليدين تعود الأخرى
  تلقائياً إلى `GRAB_ONE`.
- **FIST DELETE**: قبضة مستمرة `1.0s` مع مكعب محدّد → حذف بتلاشٍ متقلّص (`DIE_DURATION`).
- **HUD POSE**: كفّان مفتوحتان ومتباعدتان `1.2s` → تبديل ظهور الواجهة.

### 5.5 الفيزياء

- تكامل أويلر شبه الضمني بخطوة `dt` مقيدة بـ 50ms، جاذبية `-6.0`.
- أرضية على `GROUND_Y = -0.45` مع ارتداد `0.38` واحتكاك خطي/زاوي عند التلامس.
- تصادمات المكعبات تقريب كروي (`r = 0.58 · edge`) مع تصحيح موضعي ودفع نبضي؛ المكعب الممسوك كتلة لا نهائية
  يدفع غيره ولا يتأثر.
- حدود عالم ناعمة تمنع فقدان المكعبات، و`spawnT < 1` يوقف الفيزياء أثناء حركة الظهور.

---

## 6. المؤثرات البصرية

- **المكعب**: Superellipsoid (أسّ `ε = 0.22`) يُولَّد إجرائياً بـ 32×56 قطعة، فيبدو مكعباً بحواف مشطوفة
  ناعمة تلتقط اللمعات.
- **الإضاءة**: نصف كروية (سماء/أرض) + ضوء رئيسي دافئ + تعبئة باردة + ارتداد من الأرض، مع لمعان Blinn-Phong
  (أسّان 110 و16)، وحافة Fresnel.
- **التحديد**: توهّج انبعاثي نابض + **Bloom حقيقي**: يُرسم المكعب المحدَّد/المولود في FBO بنصف الدقة،
  ثم ضبابية غاوسية 9 نقاط أفقياً وعمودياً، ثم دمج جمعي فوق المشهد.
- **الظلال**: رباعية تدرّج شعاعي على الأرضية تتّسع وتخفت مع الارتفاع.
- **الحركة**: `easeOutBack` للظهور مع دوران، Slerp للإمساك، تلاشٍ تربيعي للحذف، ومؤشرات HUD متحركة.

---

## 7. الأداء

- **لا تجميد للكاميرا**: التحليل يعمل على خيط منفصل مع `STRATEGY_KEEP_ONLY_LATEST`، والاستدلال
  `LIVE_STREAM` غير متزامن، والرسم لا ينتظر أياً منهما.
- **تقييد المعدل**: إرسال إطار إلى MediaPipe كل `41ms` (24fps) افتراضياً و`66ms` (15fps) في الوضع الاقتصادي.
- **تقليل البيانات**: التحليل يطلب `RGBA_8888` مباشرة (تحويل أسرع إلى Bitmap)، بدقة 640×480.
- **إدارة تكيفية**: إذا هبط متوسط FPS تحت 26 لثلاث نوافذ (0.5s) يُطفأ الـ Bloom وتُخفَّض سرعة التتبّع،
  ويعود تلقائياً عند تجاوز 42 FPS.
- **نواة أصلية**: خطوة الفيزياء لكل المكعبات (حتى 16 مكعباً = 120 زوجاً) وتوليد الشبكة (1881 رأساً)
  تجري في C++؛ نداء JNI واحد لكل إطار، بلا تخصيص ذاكرة، والدوال المثلثية/الأسية تُحسب مرة واحدة خارج الحلقة.
- **ذاكرة**: `HandFrame`/`HudSnapshot` كائنات صغيرة تُستبدل كل إطار (بدون تجميع)، والمخازن المؤقتة للـ GL
  تُنشأ مرة واحدة، والـ Bloom بنصف الدقة.
- **محاولة GPU أولاً** لـ MediaPipe مع رجوع تلقائي إلى CPU عند الفشل.
- الأجهزة المتوسطة/الضعيفة: عدّل `ANALYSIS_FPS_NORMAL` و`MAX_HANDS` و`FOV` في `AppConfig` إن لزم.

---

## 8. الاختبارات

```bash
./gradlew testDebugUnitTest
```

19 اختباراً تشغّل `SceneController` فعلياً بإحداثيات يد صناعية (نفس تنسيق MediaPipe) وتتحقق من:

| الاختبار | يتحقق من |
|---|---|
| `pinchOnEmptySpaceThenOpen_spawnsCubeAtPointer` | القرصة ثم الفتح تنشئ مكعباً تحت المؤشر وعلى العمق الصحيح |
| `grabMoveAndRelease_carriesCubeThenLeavesItWithPhysics` | التحويم يحدّد، القرصة تمسك، التحريك يتبع اليد، والإفلات يسقط بالفيزياء |
| `twoHandsSpreadingApart_scalesCubeProportionally` | مضاعفة المسافة = مضاعفة الحجم، تنصيفها = تنصيف الحجم، والثبات بعد الإفلات |
| `secondHandJoiningGrab_enablesScaling_andLeavingItKeepsSingleHandGrab` | انضمام اليد الثانية لعملية إمساك قائمة ثم مغادرتها |
| `pushingHandTowardCamera_movesCubeAway_pullingBringsItCloser` | الدفع للأمام يبعد المكعب، السحب يقربه، والرمي يستمر بعد الإفلات |
| `rotatingHandWhileGrabbing_rotatesCubeInTheSameVisualDirection` | دوران اليد 30° يدوّر المكعب 30° في الاتجاه البصري الصحيح |
| `fistHold_deletesOnlyTheSelectedCubeAfterOneSecond` | القبضة القصيرة لا تحذف، والثانية الكاملة تحذف المحدَّد فقط |
| `resetScene_removesAllCubesAndClearsSelection` / `pinchOnEmptySpaceAfterReset_createsNewCubeAgain` | إعادة الضبط |
| `bothOpenPalmsHeldApart_requestsHudToggle` | إيماءة إخفاء/إظهار الواجهة (مرة واحدة لكل مرة) |
| `MathTest` (7) | رحلة الشاشة↔العالم، نصف القطر، Center-crop، الكواتيرنيونات، Slerp، التكامل |
| `NativeParityTest` (2) | البديل Kotlin للفيزياء والشبكة يطابق القيم الذهبية التي يجتازها C++ في `host_test` |

> الاختبارات لا تحتاج جهازاً؛ تعمل على JVM. (استُخدمت `unitTests.isReturnDefaultValues = true` لأن
> `android.graphics.Color` فقط هو ما يعتمد على Android في منطق المشهد.)
> اختبار النواة الأصلية على الحاسوب (`cpp/tests/run_host_test.sh`) يحتاج `g++` أو `clang++` فقط، ويُشغَّل
> يدوياً لأنه لا يعتمد على Gradle — راجع القسم 4.1.

---

## 9. أهم قيم الضبط (`core/AppConfig.kt`)

| القيمة | الافتراضي | الأثر |
|---|---|---|
| `FOV_Y_DEG` | `62°` | مجال الرؤية الافتراضي؛ يكبر/يصغر حجم العالم الظاهري |
| `DEFAULT_CUBE_EDGE` | `0.24` | حجم المكعب الافتراضي |
| `SPAWN_DEPTH` | `1.15` | بُعد نقطة إنشاء المكعبات |
| `GROUND_Y` | `-0.45` | ارتفاع الأرضية غير المرئية (مكان استقرار المكعبات وظلالها) |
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
| «Hand tracking unavailable» | فشل تحميل النموذج — تأكد من وجود `app/src/main/assets/hand_landmarker.task` (مضغوط `noCompress`) |
| الكاميرا تعمل لكن لا مؤشر | أبقِ اليد كاملة داخل الإطار على بُعد 25–50 سم، بإضاءة جيدة، والكفّ مواجهاً للكاميرا |
| المؤشر يبتعد عن الإصبع | تأكد أن المعاينة والتحليل بنفس النسبة (4:3) — مضبوطان في `CameraController` |
| بطء / حرارة | يُفعّل الوضع الاقتصادي تلقائياً؛ يمكن خفض `ANALYSIS_FPS_NORMAL` أو `MAX_HANDS = 1` |
| الجهاز لا يفتح التطبيق | يتطلب OpenGL ES 3.0 (معلن في `uses-feature`)، ومعظم أجهزة 2017+ تدعمه |
| المحاكي | غير مدعوم لتتبّع اليد (لا توجد مكتبة MediaPipe x86_64 ولا كاميرا حقيقية) |
| بعد إخفاء الواجهة لا تعود | استخدم إيماءة الكفّين المفتوحتين والمتباعدتين لثانية |
| فشل البناء: `NDK not configured` / `CMake … not found` | ثبّت `ndk;27.0.12077973` و`cmake;3.22.1` من SDK Manager (أو `sdkmanager` كما في القسم 3) |

---

## 11. حدود معروفة وأفكار تطوير

- **ليست ARCore**: لا يوجد كشف مستويات حقيقية؛ الأرضية الظاهرية ثابتة في فضاء الكاميرا، والظلال إيهامية.
  النتيجة «إحساس واقع مختلط» ممتاز للتفاعل، وليست تثبيتاً مترياً دقيقاً.
- الكاميرا الافتراضية بزاوية ثابتة 62° (غير معايرة لكل جهاز)؛ يمكن قراءة FOV الحقيقي من `CameraCharacteristics`
  لتحسين التطابق.
- اتجاه الشاشة عمودي (Portrait) لضمان ثبات تحويل الإحداثيات.
- `z` من MediaPipe ضجيجه أعلى من `x/y`، لذا دوران اليد يمر بتنعيم Slerp ويُتجاهل القفز > 1 راديان.
- أفكار: كشف مستويات بالذكاء الاصطناعي، مشاركة المشهد، تسجيل/تصدير، أصوات تفاعلية، كائنات إضافية
  (كرات/أهرامات)، دعم اليد اليسرى بتحكم منفصل، ودجت خصائص موسّع.

---

## 12. الاعتمادات

- [MediaPipe Tasks Vision](https://developers.google.com/mediapipe) — Apache 2.0، نموذج `hand_landmarker` (float16).
- [AndroidX CameraX](https://developer.android.com/jetpack/androidx/releases/camera) — Apache 2.0.
- [Kotlin](https://kotlinlang.org) / Gradle / Android Gradle Plugin.

> أذونات التطبيق: **الكاميرا فقط**. لا إنترنت ولا تخزين ولا موقع.
