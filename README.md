# دفتر (Daftar)

جایگزین Word، Excel و PowerPoint برای اندروید — فارسی و راست‌چین، کاملاً آفلاین، بدون تبلیغ.
طراحی از زبان «نویسا»ی صدابُر گرفته شده: کاغذ ‎#F4EFE6‎، جوهر ‎#1D1B18‎، شنگرف ‎#AE3A1F‎، قلم امیری برای سرتیترها و وزیرمتن برای متن.

## چرا این معماری

باز و ویرایش کردن **همه** قالب‌ها بدون خرابی (doc/xls/ppt قدیمی، docx/xlsx/pptx، pptm/docm/xlsm، ppsx، odt/ods/odp، rtf، csv) فقط با یک موتور اداری کامل شدنی است.
دفتر روی **هسته Collabora Office** (شاخه‌ی تولیدی LibreOffice با سازگاری بهتر با فایل‌های مایکروسافت، مجوز MPL-2.0) سوار است و از طریق **LibreOfficeKit (LOK)** با آن حرف می‌زند؛
همان روشی که Collabora Office اندروید/iOS به کار می‌برد. رابط کاربری کاملاً بومی (Kotlin + Jetpack Compose) است، نه WebView.

```
:engine   — دروازه‌ی موتور
  org.libreoffice.kit.*        پیوندهای JNI خود LibreOffice (بدون تغییر، با build-engine.sh همگام می‌شوند)
  OfficeEngine                 راه‌اندازی یک‌باره، یک thread اختصاصی برای همه‌ی فراخوانی‌های LOK، رمز سند
  DocSession                   یک سند باز: رندر تایل، ورودی، فرمان‌های UNO، ذخیره، رویدادهای تجزیه‌شده (Flow)
  Geometry / DocKind / Uno     مختصات twip، قالب‌ها، سازنده‌ی آرگومان‌های UNO
:app
  data/      DocumentRepository (SAF ⇄ کپی محلی، نوشتن برگشتی)، RecentStore (DataStore)، BlankTemplates (ODF خالی روی خود گوشی)
  media/     PresentationMedia (استخراج صدا/ویدیوی هر اسلاید + تشخیص پخش خودکار/حلقه/صدای گذار)، MediaController (Media3)
  ui/editor  EditorViewModel، DocumentCanvas (رندر تایلی با زوم √2 و کش LRU)، DocInputView (کیبورد فارسی/IME)، نوار ابزارها
  ui/show    SlideShow (نمایش تمام‌صفحه + پخش خودکار صدا)
  ui/home    خانه: فایل‌های اخیر، سنجاق، فیلتر، سند/کاربرگ/ارائه‌ی تازه
```

**اصول:** LOK thread-safe نیست → همه‌ی فراخوانی‌ها روی یک thread («lok») با پشته‌ی ۶۴ مگابایتی؛ callbackها فقط تجزیه و به Flow فرستاده می‌شوند.
ورودی کیبورد از یک Channel ترتیبی می‌گذرد تا هیچ حرفی جابه‌جا نشود. UI هیچ‌وقت مستقیم به org.libreoffice.kit دست نمی‌زند.

## صدا و ویدیو در پاورپوینت

رندر تایلی LOK شکل‌های رسانه‌ای را فقط به‌صورت تصویر می‌کشد و پخش نمی‌کند. دفتر این را خودش حل می‌کند:
- pptx/pptm/ppsx: بسته‌ی OOXML مستقیم خوانده می‌شود؛ ترتیب اسلایدها از presentation.xml، رسانه‌ها از rels هر اسلاید (a:audioFile، a:videoFile، p14:media)، و از p:timing تشخیص داده می‌شود کدام صدا **خودکار** شروع شود (playFrom بیرون از clickEffect)، کدام **حلقه** است، و **صدای گذار** اسلاید (p:sndAc).
- ppt/pps/odp: هسته اول یک کپی pptx می‌سازد (صداها را منتقل می‌کند) و همان مسیر بالا اجرا می‌شود.
- پخش با AndroidX Media3/ExoPlayer؛ دو پخش‌کننده (صدای اسلاید + صدای گذار/پس‌زمینه). در ویرایشگر هر رسانه یک دکمه است؛ در «نمایش» طبق تنظیم فایل خودکار پخش می‌شود. ویدیو در PlayerView.

## ذخیره

- فایل اصلی قابل‌نوشتن: `.uno:Save` با همان فیلتر ورود → ppt همان ppt می‌ماند و ماکروهای pptm/docm/xlsm حفظ می‌شوند؛ بعد روی خود فایل (SAF) بازنویسی می‌شود.
- فایل فقط‌خواندنی یا سند تازه: «ذخیره به‌عنوان» با انتخاب قالب (docx/doc/odt/rtf/pdf/…).
- خروجی PDF و اشتراک‌گذاری از طریق FileProvider. فایل‌های رمزدار: پنجره‌ی رمز (باز کردن و رمز ویرایش).

## ساخت

```bash
export ANDROID_HOME=… ANDROID_NDK_HOME=…
./scripts/fetch-engine.sh          # موتور آماده‌ی LibreOffice 26.2 (چند ثانیه)
# یا: ./scripts/build-engine.sh     # ساخت هسته‌ی Collabora از سورس (۱ تا ۳ ساعت)
./gradlew :app:assembleRelease     # (یا در Android Studio باز کن؛ wrapper را با `gradle wrapper` بساز)
```
برای امضا، `keystore.properties` (storeFile/storePassword/keyAlias/keyPassword) را کنار پروژه بگذار؛ git آن را نادیده می‌گیرد.
شاخه‌ی هسته با `CORE_BRANCH` عوض می‌شود (مثلاً یک شاخه‌ی libreoffice-*).

## محدودیت‌های صادقانه

- انیمیشن‌ها و جلوه‌های گذار اسلاید در نمایش کشیده نمی‌شوند (اسلایدها ثابت رندر می‌شوند)؛ صداهای آن‌ها پخش می‌شود.
- ماکروهای VBA اجرا نمی‌شوند (به دلایل امنیتی)، ولی هنگام ذخیره حفظ می‌شوند.
- حجم APK با هسته حدود ۱۰۰ تا ۱۵۰ مگابایت است (فقط arm64-v8a).
- قلم‌های فارسی سند اگر روی گوشی نباشند با Noto Naskh/Vazirmatn سیستم جایگزین می‌شوند.
- این سورس بدون بیلد تحویل شده؛ اولین بیلد ممکن است چند خطای کامپایل جزئی داشته باشد.

## مجوزها

هسته Collabora/LibreOffice: MPL-2.0 (کد منبع هسته باید همراه نسخه‌ی منتشرشده در دسترس باشد؛ لینک مخزن کافی است).
Media3/AndroidX/Kotlin: Apache-2.0. وزیرمتن و امیری: SIL OFL.
