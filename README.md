# دفتر (Daftar)

جایگزین Word، Excel و PowerPoint برای اندروید — فارسی و راست‌چین، کاملاً آفلاین، بدون تبلیغ.
طراحی از زبان «نویسا»ی صدابُر گرفته شده: کاغذ ‎#F4EFE6‎، جوهر ‎#1D1B18‎، شنگرف ‎#AE3A1F‎، قلم امیری برای سرتیترها و وزیرمتن برای متن.

## چرا این معماری

باز و ویرایش کردن **همه** قالب‌ها بدون خرابی (doc/xls/ppt قدیمی، docx/xlsx/pptx، pptm/docm/xlsm، ppsx، odt/ods/odp، rtf، csv) فقط با یک موتور اداری کامل شدنی است.
دفتر روی **هسته‌ی LibreOffice** (نسخه‌ی آماده‌ی 26.2 از F-Droid؛ یا Collabora با build-engine.sh، مجوز MPL-2.0) سوار است و از طریق **LibreOfficeKit (LOK)** با آن حرف می‌زند؛
همان روشی که LibreOffice Viewer و Collabora Office اندروید به کار می‌برند. رابط کاربری کاملاً بومی (Kotlin + Jetpack Compose) است، نه WebView.

```
:engine   — دروازه‌ی موتور
  org.libreoffice.kit.*        پیوندهای JNI خود LibreOffice (بدون تغییر، با build-engine.sh همگام می‌شوند)
  AssetUnpacker                کپی assets/unpack به dataDir پیش از init (بدون آن موتور کرش می‌کند)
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
export ANDROID_HOME=…
./scripts/fetch-engine.sh          # موتور آماده‌ی LibreOffice 26.2.7.3 از F-Droid (پین‌شده با SHA-256، چند ثانیه)
# یا: ./scripts/build-engine.sh     # ساخت هسته از سورس (۱ تا ۳ ساعت)
gradle :app:assembleRelease        # Gradle 8.10.2
```
در GitHub Actions، workflow «Build Daftar» (اجرای دستی یا تگ v*) همین مراحل را اجرا می‌کند و APK را با نام Daftar-apk می‌دهد.
امضا: اگر secretهای `DAFTAR_KEYSTORE_BASE64` و `DAFTAR_STORE_PASSWORD` باشند، با کلید دائمی دفتر امضا می‌شود (نسخه‌ی جدید روی قبلی نصب می‌شود)؛
وگرنه با کلید debug (قابل نصب، ولی برای نصب روی نسخه‌ی امضاشده با کلید دائمی باید اول آن را پاک کرد).
محلی: `keystore.properties` (storeFile/storePassword/keyAlias/keyPassword) کنار پروژه؛ git آن را نادیده می‌گیرد.

### راه‌اندازی موتور (نکته‌ی حیاتی)
هسته انتظار دارد `assets/unpack/**` به‌صورت فایل واقعی در `dataDir` برنامه باشد (`program/*.rdb`، `etc/fonts/fonts.conf`، `user/fonts`).
LibreOffice Viewer این کپی را خودش در Java انجام می‌دهد؛ نسخه‌های 1.0.0/1.0.1 دفتر این کار را نمی‌کردند و موتور هنگام راه‌اندازی کرش می‌کرد.
از 1.0.2، `AssetUnpacker` این کپی را (با مهر نسخه، فقط بعد از نصب/به‌روزرسانی) پیش از `LibreOfficeKit.init` انجام می‌دهد.

### گزارش خطا
تنظیمات ← «ارسال گزارش خطا» (یا دکمه‌ی همین نام در صفحه‌ی خطای موتور): لاگ راه‌اندازی موتور، علت بسته‌شدن‌های قبلی (کرش native هم، اندروید ۱۱+)، آخرین کرش Java و logcat خود برنامه را در یک فایل متنی به اشتراک می‌گذارد.

## محدودیت‌های صادقانه

- انیمیشن‌ها و جلوه‌های گذار اسلاید در نمایش کشیده نمی‌شوند (اسلایدها ثابت رندر می‌شوند)؛ صداهای آن‌ها پخش می‌شود.
- ماکروهای VBA اجرا نمی‌شوند (به دلایل امنیتی)، ولی هنگام ذخیره حفظ می‌شوند.
- حجم APK با هسته حدود ۱۰۰ تا ۱۵۰ مگابایت است (فقط arm64-v8a).
- قلم‌های فارسی سند اگر روی گوشی نباشند با Noto Naskh/Vazirmatn سیستم جایگزین می‌شوند.

## مجوزها

هسته Collabora/LibreOffice: MPL-2.0 (کد منبع هسته باید همراه نسخه‌ی منتشرشده در دسترس باشد؛ لینک مخزن کافی است).
Media3/AndroidX/Kotlin: Apache-2.0. وزیرمتن و امیری: SIL OFL.

## موتور سبک (Slim) روی ماشین مجازی

روی یک اوبونتو ۲۴.۰۴ (۴ هسته، ۱۵ گیگ رم + ۸ گیگ swap، حدود ۶۰ گیگ فضای آزاد):

```bash
git clone https://github.com/akbari138500-coder/daftar && cd daftar
bash scripts/vm-setup.sh          # یک‌بار: پیش‌نیازها، SDK، NDK r28c
source ~/.daftar-env
tmux new -s core                  # بیلد چند ساعت طول می‌کشد
GH_TOKEN=<توکن> bash scripts/build-engine.sh
```

خروجی `out/engine-slim-arm64.tar.zst` است و با GH_TOKEN در ریلیز `engine-slim` آپلود می‌شود؛
بعد در Actions: Build Daftar → Run workflow → engine = slim.
پیش‌فرض پایگاه‌داده و افزونه‌ها را هم حذف می‌کند؛ اگر بیلد نشد `SAFE=1` بزنید. ماکروها نگه داشته می‌شوند تا docm/xlsm/pptm موقع ذخیره ماکرویشان را از دست ندهند.
در GitHub Actions: «Build slim office core» → Run workflow (اگر ۶ ساعت کافی نبود، دوباره اجرا کنید؛ از ccache ادامه می‌دهد).
`LTO=1` کتابخانه را کوچک‌تر و سریع‌تر می‌کند ولی رم زیادی می‌خواهد. پیش‌فرض فقط فونت‌های لازم (Carlito، Caladea، Liberation، DejaVu، Amiri، Noto Naskh) می‌ماند؛ `PRUNE_FONTS=0` همه را نگه می‌دارد.
