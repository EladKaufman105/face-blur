# העלאת ONIT ל-Google Play

המדריך הזה מסביר איך מכינים את הקובץ ש-Google Play צריך, ומה עונים בטפסים של Play Console. את הכול אפשר לעשות מהדפדפן בטלפון.

## בקיצור

- ל-Google Play מעלים קובץ **AAB** (לא APK).
- את הקובץ חותמים ב**מפתח העלאה** חדש וסודי. המפתח הישן של ה-APK ב-GitHub גלוי לכולם, ולכן אסור להשתמש בו ב-Play.
- הגרסאות ב-GitHub ממשיכות לעבוד כמו קודם.
- המזהה של האפליקציה ב-Play הוא `com.eladkaufman.onit`, והוא **קבוע לתמיד**. [Google: שם החבילה קבוע](https://support.google.com/googleplay/android-developer/answer/113469)
- האפליקציה מ-Play **מותקנת לצד** האפליקציה מ-GitHub (`com.elad.faceblur`) ולצד ONIT Beta. אלה אפליקציות נפרדות, וכל אחת מתעדכנת רק מהמקור שלה.
- **פרויקטים, תבניות, הגדרות ומודלים לא עוברים ביניהן לבד**, ואין באפליקציה ייצוא או ייבוא של פרויקטים. בגרסת Play צריך להוריד את המודלים שוב. סרטונים שנשמרו לגלריה (`Movies/ONIT`) וקובצי כתוביות (`Download/ONIT`) נשארים בטלפון, ואפשר לפתוח אותם גם בגרסת Play. **לפני שמסירים את הגרסה הישנה** כדאי לייצא כל פרויקט שחשוב: ההסרה מוחקת את הפרויקטים.
- כשגרסת Play וגרסת GitHub מותקנות יחד, שתיהן נקראות ONIT, וגם בתפריט השיתוף יופיעו שתיים.

## לפני הכול: ליצור את האפליקציה ב-Play Console

כבר יש לך חשבון מפתח מאומת, אז מתחילים כאן:

1. היכנס ל-https://play.google.com/console
2. לחץ **Create app**.
3. מלא: שם `ONIT`, שפת ברירת מחדל, **App** (לא Game), **Free**, ואשר את ההצהרות. שים לב: אפליקציה שהוצעה בחינם [לא יכולה להפוך אחר כך לאפליקציה בתשלום](https://support.google.com/googleplay/android-developer/answer/6334373).
4. אם מבקשים שם חבילה (package name), כתוב בדיוק `com.eladkaufman.onit`. Play רושם את השם לחשבון שלך. [Android: רישום שם החבילה](https://developer.android.com/developer-verification/guides/google-play-console)

## שלב 1: לשמור את מפתח ההעלאה

תקבל שלושה דברים:

1. קובץ המפתח (`upload.keystore`).
2. קובץ טקסט עם אותו מפתח כטקסט (`upload-keystore-base64.txt`).
3. סיסמה.

שמור את שלושתם במקום פרטי (למשל במנהל סיסמאות). אל תעלה אותם ל-GitHub כקבצים, ואל תשלח אותם לאף אחד.

זה רק מפתח ההעלאה. את המפתח שחותם על האפליקציה אצל המשתמשים Google יוצרת ושומרת לבד: **השאר את ברירת המחדל, ואל תבחר Change key.**

אם מפתח ההעלאה אבד או דלף, אפשר לבקש ב-Play Console להחליף מפתח העלאה. [Google: Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)

## שלב 2: להוסיף את שני הסודות ב-GitHub

1. בדפדפן בטלפון, היכנס ל-github.com והתחבר.
2. פתח את https://github.com/EladKaufman105/face-blur/settings/secrets/actions
   (אם התפריט לא מופיע, בחר בדפדפן "אתר למחשב").
3. לחץ **New repository secret**.
4. בשדה Name כתוב: `PLAY_UPLOAD_KEYSTORE_BASE64`
   בשדה Secret הדבק את **כל** הטקסט מהקובץ `upload-keystore-base64.txt`. לחץ **Add secret**.
5. לחץ שוב **New repository secret**.
6. בשדה Name כתוב: `PLAY_UPLOAD_KEYSTORE_PASSWORD`
   בשדה Secret הדבק את הסיסמה, בלי רווח או שורה ריקה בסוף. לחץ **Add secret**.

אחרי השמירה GitHub לא מציג שוב את הערכים. זה תקין.

## שלב 3: להכין את הקובץ

1. פתח את https://github.com/EladKaufman105/face-blur/actions/workflows/play.yml
2. לחץ **Run workflow**. השאר את Branch על `develop`.
3. בשדה **tag**:
   - ריק = הגרסה היציבה שפורסמה אחרונה.
   - מספרי הגרסאות התחילו מחדש מ-0.9.0. עד ש-0.9.0 יוצאת אל תשאיר ריק (זה ייקח את 1.4.0 הישנה): כתוב תג של בטא חדשה.
   - לבדיקה סגורה אפשר לכתוב תג של בטא, למשל `v0.9.0-beta.2`.
4. לחץ את הכפתור הירוק **Run workflow** וחכה שיסתיים (וי ירוק).

אם זה נכשל, פתח את ההרצה וקרא את השורה האדומה:

- "Missing secret(s)": חסר אחד הסודות משלב 2.
- שגיאה עם המילים keystore password: הסיסמה לא הודבקה נכון. הוסף שוב את הסוד השני.
- "This tag is older than the Google Play build": הגרסה שבחרת נבנתה לפני שהוספנו את התמיכה ב-Play. בחר בטא או גרסה חדשה יותר.

## שלב 4: להוריד את הקובץ

1. בתחתית דף ההרצה, תחת **Artifacts**, לחץ על `ONIT-<גרסה>-play.aab`.
2. מה שיורד הוא קובץ **ZIP**. פתח אותו באפליקציית הקבצים וחלץ. בפנים נמצא קובץ ה-`.aab`.
3. את קובץ ה-`.aab` מעלים ב-Play Console לגרסה חדשה (Create new release).

הקובץ נשמר ב-GitHub 30 יום. אפשר תמיד להריץ שוב. המאגר ציבורי, ולכן כל מי שמחובר ל-GitHub יכול להוריד אותו. אין בו שום דבר סודי.

### מספר גרסה (versionCode)

Play לא מקבל פעמיים את אותו מספר versionCode. [Android: מספרי גרסה](https://developer.android.com/studio/publish/versioning) לכן הבנייה קובעת אותו לבד: מספר הבנייה כפול 10 לבטא, וכפול 10 ועוד 1 לגרסה יציבה. למשל בנייה 400: בטא `4000`, יציבה `4001`.

מה זה אומר בשבילך: **לכל שחרור מכינים קובץ חדש ומעלים אותו.** לבדיקה סגורה אפשר להעלות בטא, ואחר כך להעלות את הגרסה היציבה גם אם נוצרה מאותה בטא. לייצור (Production) מעלים תמיד את הקובץ של הגרסה היציבה, ולא מקדמים אליו בנייה ששמה מסתיים ב-`-beta.N`.

## לפני הפרסום: בדיקה סגורה

לחשבון מפתח **אישי** שנפתח אחרי 13 בנובמבר 2023 חייבים בדיקה סגורה עם לפחות **12 בודקים** שנשארים רשומים **14 יום ברצף**, ורק אז אפשר לבקש גישה לייצור. [Google: דרישות בדיקה](https://support.google.com/googleplay/android-developer/answer/14151465)

## טפסי Play Console

רוב הטפסים נמצאים תחת **Monitor and improve > Policy and programs > App content**. [Google: הכנת האפליקציה לבדיקה](https://support.google.com/googleplay/android-developer/answer/9859455)

### שירותי חזית (Foreground service)

לכל סוג צריך לכתוב מה הפיצ'ר עושה, מה קורה למשתמש אם המערכת דוחה או עוצרת אותו, ולצרף קישור לסרטון שמראה איך מפעילים אותו. [Google: דרישות שירות חזית](https://support.google.com/googleplay/android-developer/answer/13392821), [Android: סוגי שירותים](https://developer.android.com/develop/background-work/services/fgs/service-types)

| מה באפליקציה | סוג השירות |
|---|---|
| עיבוד כמה סרטונים | `mediaProcessing` באנדרואיד 15 ומעלה. `dataSync` באנדרואיד 10 עד 14 (וגם כגיבוי ב-15 ומעלה, אם המערכת מסרבת) |
| יצירת כתוביות | כמו עיבוד כמה סרטונים |
| הורדת מודלים | `dataSync` בכל הגרסאות |

באנדרואיד 15 ומעלה, כל אחד משני הסוגים מוגבל בדרך כלל ל-6 שעות בכל 24 שעות.

**mediaProcessing** (בחר את המקרה Media transcoding). טקסט מוצע:

> The user picks videos and starts processing (face blur, subtitles, export to new video files). It runs with a progress notification and a Cancel button so it can finish with the screen off. If it is deferred or interrupted, the remaining videos are not produced and subtitle creation stops until the user continues it; videos already saved are kept.

סרטון הדגמה (הקלטת מסך באנדרואיד 15 ומעלה):

1. במסך הבית לחץ **כמה סרטונים** ובחר שני סרטונים.
2. לחץ **התחל עיבוד**.
3. צא למסך הבית של הטלפון ופתח את ההתראות: רואים התקדמות וכפתור **בטל הכל**.
4. חזור לאפליקציה והראה שהסרטונים נשמרו.
5. באותו סרטון (או בסרטון נוסף): פתח סרטון בעורך, לחץ **צור כתוביות**, צא מהאפליקציה והראה את ההתראה "יוצר כתוביות" עם כפתור **עצור**.

**dataSync** (שני שימושים). טקסט מוצע:

> 1) Network transfer (download): after the user taps Download, the app downloads an on-device model file, with a progress notification and a Cancel button. If it is interrupted, the feature that needs the model can't be used until the download resumes.
> 2) Local processing: on Android 14 and lower, which have no media processing type (and as a fallback on newer versions), the same user-started video processing and subtitle creation run as data sync. If interrupted, the user's output is not produced.

סרטון הדגמה:

1. הגדרות > **מודלים**, לחץ להורדת מודל (גדול, כדי שיהיה זמן), צא מהאפליקציה והראה את ההתראה "מוריד מודלים" עם **ביטול**.
2. רצוי גם, במכשיר עם אנדרואיד 14 או ישן יותר: אותן פעולות כמו בסרטון של mediaProcessing.

את הסרטונים מעלים למשל ל-YouTube כ"לא רשום" ומדביקים את הקישור.

### הרשאות

| הרשאה | למה |
|---|---|
| `INTERNET` | להורדת המודלים (גם חבילות התרגום) |
| `ACCESS_NETWORK_STATE` | לדעת אם הרשת היא Wi-Fi או סלולרית |
| `FOREGROUND_SERVICE`, `..._DATA_SYNC`, `..._MEDIA_PROCESSING` | להמשיך עבודה עם המסך כבוי |
| `POST_NOTIFICATIONS` | התראות התקדמות |
| `WAKE_LOCK` | שהמעבד לא יירדם באמצע עבודה |

יש גם הרשאה פנימית (`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`) שספריה של Android מוסיפה. אין גישה לגלריה (המשתמש בוחר קבצים בבורר של המערכת), אין מצלמה, מיקרופון, מיקום או אנשי קשר.

### מדיניות פרטיות

Play דורש קישור למדיניות פרטיות **גם בדף החנות וגם בתוך האפליקציה**. [Google](https://support.google.com/googleplay/android-developer/answer/9859455)

- בתוך האפליקציה: הגדרות > **מדיניות פרטיות**.
- בדף החנות, בשדה Privacy policy: `https://eladkaufman.com/face-blur/privacy/`

הדף עולה לכתובת הזו רק עם השחרור היציב הבא. לפני ההגשה, פתח את הכתובת בדפדפן ובדוק שהדף מופיע.

### מודעות (Ads)

**No**. אין באפליקציה מודעות.

### גישה לאפליקציה (App access / Sign-in details)

כל האפליקציה פתוחה בלי התחברות, בלי חשבון ובלי תשלום. כדאי להוסיף הערה לבודק:

> No login. On first use, the app asks to download on-device models (tap Download, Wi-Fi recommended). Face blur needs the face model.

### דירוג תוכן (Content rating)

ממלאים את השאלון ובוחרים בקטגוריה של כלי / עריכה (לא משחק ולא רשת חברתית). לפי הקוד:

- אין תוכן אלים, מיני, הימורים, סמים או שפה גסה שמגיע עם האפליקציה.
- אין תקשורת בין משתמשים ואין פרסום תוכן בתוך האפליקציה.
- אין שיתוף מיקום.
- אין רכישות.

קרא כל שאלה וענה לפי מה שכתוב כאן. אם שאלה לא מכוסה, אל תנחש, שאל.

### קהל יעד (Target audience)

כמו ב-DVLP: **13 ומעלה** (שלוש הקבוצות 13–15, 16–17 ו-18 ומעלה). לא לסמן אף קבוצה מתחת לגיל 13: היא מחייבת לעמוד במדיניות המשפחות של Google, וגם מדיניות הפרטיות שלנו אומרת ש-ONIT לא מיועד לילדים מתחת לגיל 13. במדינות מסוימות גם בני 13 עד 17 נחשבים ילדים. [Google: קהל יעד](https://support.google.com/googleplay/android-developer/answer/9285070)

### איסוף מידע (Data safety)

**התשובה: ONIT לא אוסף ולא משתף מידע.** גם כשלא אוספים כלום חייבים למלא את הטופס ולתת קישור למדיניות הפרטיות. [Google: הטופס](https://support.google.com/googleplay/android-developer/answer/10787469)

למה:

- אצל Google "לאסוף" פירושו להוציא מידע מהמכשיר, גם דרך ספרייה של מישהו אחר. מה שמעובד רק על המכשיר לא נחשב.
- הסרטונים, הקול, הפנים, הכתוביות והתרגום מעובדים על המכשיר בלבד.
- אין באפליקציה ספרייה ששולחת נתונים. ספריית התרגום של Google (ML Kit) הוסרה, והתרגום נעשה במנוע פתוח בתוך האפליקציה. בכל בנייה CI בודק שאין ב-APK וב-AAB רכיבים של ML Kit, ‏datatransport, ‏Firebase או Google Play services (`ci/check-telemetry.py`).
- האפליקציה מתחברת לאינטרנט רק כדי להוריד מודלים (מ-GitHub, מ-Hugging Face, מהאחסון של Mozilla ומ-Google). היא לא שולחת שם שום דבר על המשתמש. כמו בכל הורדה, השרת רואה את כתובת ה-IP, והמפתח לא מקבל אותה ולא משתמש בה.
- דוח תקלה נשלח רק אם המשתמש לוחץ "שלח" ובוחר לאן. Google לא מחשיבה שיתוף כזה, שהמשתמש עשה בעצמו ומצפה לו, כ-sharing.
- נתוני הקריסות ש-Google Play אוספת בעצמה (ממי שהסכים בטלפון) נאספים על ידי Google ולא על ידי האפליקציה, ולכן לא מסמנים אותם כאן. כך אנחנו מבינים את ההנחיות; הדף של Google לא מתייחס לזה במפורש.

מה עונים בטופס (**App content > Data safety**):

1. בדף הפתיחה: **Next**.
2. **Does your app collect or share any of the required user data types?** ← **No**.
3. אם מופיעה שאלה על יצירת חשבון: **My app does not allow users to create an account**.
4. בתצוגה המקדימה צריך להופיע **No data collected** ו-**No data shared with third parties**. לוחצים **Submit**.

בשדה מדיניות הפרטיות: `https://eladkaufman.com/face-blur/privacy/` (הדף החדש עולה עם השחרור היציב הבא).

הטופס מתאר את **כל** הגרסאות שמופצות ב-Play. לכן אסור להעלות ל-Play, גם לא לבדיקה סגורה, גרסה שעדיין יש בה את ML Kit (כל גרסה מלפני השינוי הזה). אם יוסיפו בעתיד ספרייה או שרת ששולחים מידע, צריך לעדכן את הטופס ואת מדיניות הפרטיות לפני ההעלאה.

### הצהרות נוספות

- [תכונות פיננסיות](https://support.google.com/googleplay/android-developer/answer/13849271) (Financial features): אין.
- [אפליקציות בריאות](https://support.google.com/googleplay/android-developer/answer/14738291) (Health apps): אין.
- אם מופיעה הצהרה שלא כתובה כאן, אל תנחש, שאל.

### דף החנות

צריך גם אייקון, תמונת נושא, צילומי מסך, תיאור קצר, תיאור מלא וכתובת מייל. הם עוד לא הוכנו.

## דברים טכניים

- Play דורש היום לאפליקציות ולעדכונים target API 36 ומעלה, וזה מה שהאפליקציה מגדירה. [Google: target API](https://support.google.com/googleplay/android-developer/answer/11926878)
- הבנייה בודקת את הקובץ לבד: המזהה `com.eladkaufman.onit`, גרסה, target API, מעבד arm64 בלבד, יישור 16KB, רשימת ההרשאות, ושהחתימה אינה של המפתח הישן.
