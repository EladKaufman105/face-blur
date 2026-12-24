// English for the Batch feature (the Hebrew is the key; the wording is the web's, web/src/ui/templates-en.ts and i18n.ts, where there is one; `%s` of the web is `%@` here).
import Foundation

enum BatchStrings {
    static let en: [String: String] = [
        "אין עיבוד כרגע.": "Nothing is being processed.",
        "כמה סרטונים": "Several videos",
        "לבטל את העיבוד?": "Cancel processing?",
        "בטל הכל": "Cancel all",
        "הסרטון שבעיבוד ומה שממתין ייעצרו. סרטונים שכבר נשמרו נשארים.": "The video being processed and the ones waiting will stop. Videos already saved stay.",
        "מעבד סרטונים · %d מתוך %d": "Processing videos · %d of %d",
        "העיבוד מושהה": "Processing paused",
        "העיבוד הופסק": "Processing stopped",
        "העיבוד לא הסתיים": "Processing didn't finish",
        "העיבוד הסתיים": "Processing finished",
        "תבנית": "Template",
        "נשמרו %d מתוך %d": "%d of %d saved",
        "%d נכשלו": "%d failed",
        "%d לבדיקה": "%d to check",
        "העיבוד הושהה כי האפליקציה לא הייתה פתוחה. העיבוד ימשיך בחזרה לאפליקציה, והסרטון שנעצר יתחיל מחדש.": "Processing paused because the app was not in front. It goes on when you return, and the video that stopped starts again.",
        "השאר את האפליקציה פתוחה עד הסוף. כשעוזבים אותה iOS עוצרת את העיבוד: הסרטון שבעיבוד מתחיל מחדש כשחוזרים, ושום סרטון לא נשמר לפני שכל שלבי הפרטיות שלו הסתיימו.": "Keep the app open until the end. When you leave it, iOS stops the processing: the video being processed starts again when you return, and no video is saved before all of its protective steps have finished.",
        "אפשר לצאת מהאפליקציה: העיבוד ממשיך ברקע. אם iOS עוצרת אותו, הוא ממשיך כשחוזרים.": "You can leave the app: processing goes on in the background. If iOS stops it, it goes on when you return.",
        "האפליקציה נסגרה באמצע. שום דבר מהסרטון שנעצר לא נשמר: הוא יתחיל מחדש.": "The app was closed in the middle. Nothing of the video that stopped was saved: it will start again.",
        "המשך עיבוד": "Continue processing",
        "נשמרו גם כפרויקטים, בתיקייה אחת ברשימת הפרויקטים. \"בדיקה\" פותחת את הסרטון בעורך, לתיקון ולייצוא מחדש. כדאי לעבור על מה שמסומן.": "Also kept as projects, in one folder in the projects list. \"Check\" opens the video in the editor, to fix and export again. Look over what’s marked.",
        "חזרה לדף הבית": "Back to home",
        "ממתין": "Waiting",
        "קורא את הסרטון": "Reading the video",
        "מעבד": "Processing",
        "מייצא": "Exporting",
        "נשמר": "Saved",
        "נכשל": "Failed",
        "לא נמצאו פנים": "No faces found",
        "דולג": "Skipped",
        "נעצר: יתחיל מחדש": "Stopped: will start again",
        "דלג": "Skip",
        "בדיקה": "Check",
        "זיהוי לא בטוח": "Uncertain detection",
        "הסרטון לא נשמר בגלריה: שלב שמגן על הפרטיות לא הסתיים.": "The video was not saved to Photos: a step that protects privacy did not finish.",
        "שלב בתבנית לא הושלם": "A template step didn't finish",
        "העיבוד מושהה: חזרו לאפליקציה כדי להמשיך": "Processing paused: return to the app to continue",
        "תיקיות": "Folders",
        "שינוי שם": "Rename",
        "שם התיקייה": "Folder name",
        "למחוק את התיקייה?": "Delete the folder?",
        "הפרויקטים שבתיקייה יימחקו. סרטונים ששמרתם בגלריה נשארים שם.": "The projects in the folder will be deleted. Videos you saved to Photos stay there.",
        "%d סרטונים": "%d videos",
        "מזהה פנים": "Finding faces",
        "יוצר כתוביות": "Creating subtitles",
        "מעבד סאונד": "Processing sound",
        "מעבד תמונה": "Processing picture",
        "קובץ הסרטון לא נמצא": "The video file wasn't found",
        "לא הצלחנו לפתוח את הסרטון": "We couldn't open the video",
        "הסרטון לא מוכן": "The video isn't ready",
        "שלבי הפרטיות לא הסתיימו, ולכן הסרטון לא נשמר.": "A protective step didn't finish, so the video was not saved.",
        "אין הרשאת שמירה לגלריה": "No permission to save to Photos",
        "הפנים לא מטושטשות": "The faces are not blurred",
        "שינוי הקול לא הוחל": "The voice change wasn't applied",
        "הרקע של האנשים לא מוכן: אי אפשר לייצא": "The people background isn't ready: export is blocked",
        "בלי תבנית": "No template",
        "עד %d סרטונים בבת אחת, עם תבנית אחת.": "Up to %d videos at once, with one template.",
        "בוחרים כמה סרטונים ותבנית, והם מעובדים אחד אחרי השני, בלי לבדוק כל אחד בנפרד.": "Pick several videos and a template; they are processed one after another, with no checking each one first.",
        "כבר רץ עיבוד של כמה סרטונים. אפשר להתחיל עוד אחד כשהוא יסתיים.": "A batch is already running. You can start another when it finishes.",
        "עדיין לא נבחרו סרטונים.": "No videos chosen yet.",
        "הסר": "Remove",
        "בחר סרטונים": "Choose videos",
        "הוסף סרטונים": "Add videos",
        "לפני שמתחילים": "Before starting",
        "זמן משוער": "Estimated time",
        "הפנים לא יטושטשו בסרטונים האלה: בתבנית הזו אין טשטוש פנים.": "Faces will not be blurred in these videos: this template has no face blur.",
        "התחל עיבוד": "Start processing",
        "כתוביות צריכות מודל זיהוי דיבור, שמורידים פעם אחת (%d MB).": "Subtitles need a speech-recognition model, downloaded once (%d MB).",
        "המודל דורש אישור תנאים: הורידו אותו פעם אחת בלשונית הכתוביות בעורך.": "The model needs you to accept its terms: download it once in the editor's Subtitles tab.",
        "הורד את המודל": "Download the model",
        "עד %d סרטונים בבת אחת.": "Up to %d videos at once.",
        "כ-%d דקות": "About %d minutes",
        "כ-%d:%02d שעות": "About %d:%02d hours",
        "זיהוי פנים": "Finding faces",
        "נותרה פחות מדקה": "Less than a minute left",
        "נותרה כדקה": "About a minute left",
        "נותרו כ-%d דקות": "About %d minutes left",
        "נותרו כ-%d:%02d שעות": "About %d:%02d hours left",
        "שלב של התבנית לא הסתיים, ולכן הסרטון לא נשמר.": "A template step didn't finish, so the video was not saved.",
        "הייצוא נכשל": "The export failed",
        "הייצוא בוטל": "The export was cancelled",
    ]
}

enum BatchText {
    /// What the batch screens say about leaving the app.
    static var keepOpen: String { return keepOpen(canLeave: BackgroundWork.isAsked) }

    static func keepOpen(canLeave: Bool) -> String {
        if canLeave {
            return L.s("אפשר לצאת מהאפליקציה: העיבוד ממשיך ברקע. אם iOS עוצרת אותו, הוא ממשיך כשחוזרים.")
        }
        return L.s("השאר את האפליקציה פתוחה עד הסוף. כשעוזבים אותה iOS עוצרת את העיבוד: הסרטון שבעיבוד מתחיל מחדש כשחוזרים, ושום סרטון לא נשמר לפני שכל שלבי הפרטיות שלו הסתיימו.")
    }
}
