import Foundation

/// Every user-visible string of the app, in Hebrew and English. Hebrew wording follows
/// web/src/i18n.ts where a matching string exists there.
enum K: String, CaseIterable {
    case appName
    case aboutOnit
    case addBlur
    case appearance
    case areaAroundFace
    case back
    case blurNumber
    case blurred
    case cancel
    case cannotOpenVideo
    case checkingVideo
    case chipsHint
    case close
    case codec
    case delete
    case deleteProjectMessage
    case deleteProjectTitle
    case done
    case endHere
    case error
    case exportAction
    case exportFailed
    case exportPrivacyFailed
    case exportSoundKept
    case exportTitle
    case exportWithoutBlurTitle
    case exporting
    case faceNumber
    case faces
    case facesCount
    case findFaces
    case findingFaces
    case fromFiles
    case h264Hint
    case heroSubtitle
    case heroTitle
    case hevcHint
    case keepScreenOn
    case language
    case licFonts
    case licLibraries
    case licModels
    case licencesIntro
    case licencesTitle
    case look
    case manyBlurs
    case modeBlur
    case modeCover
    case modePixels
    case modelMissing
    case myProjects
    case newVideo
    case noBlurWarning
    case noExportWithoutFaces
    case noFacesFound
    case noProjects
    case onDeviceOnly
    case oneBlur
    case originalSize
    case outlines
    case photosDenied
    case preparingModel
    case projectName
    case readWriteFailed
    case redo
    case rename
    case resolution
    case savedToPhotos
    case savingToPhotos
    case settings
    case share
    case showMode
    case size
    case splitHere
    case splitHint
    case startHere
    case strength
    case tapToBlur
    case themeDark
    case themeLight
    case themeSystem
    case tryAgain
    case undo
    case versionLine
    case videoNeverLeaves
    case videoReady
    case visible
}

enum L {
    /// The language non-view code (errors) reads; AppSettings keeps it current.
    static var current: AppLanguage = .he

    static func string(_ key: K, _ lang: AppLanguage) -> String {
        guard let pair = table[key] else { return key.rawValue }
        return lang == .he ? pair.he : pair.en
    }

    static func t(_ key: K) -> String {
        string(key, current)
    }

    private static let table: [K: (he: String, en: String)] = [
        .appName: ("ONIT", "ONIT"),
        .aboutOnit: ("על ONIT", "About ONIT"),
        .addBlur: ("הוסף טשטוש", "Add blur"),
        .appearance: ("מצב תצוגה", "Appearance"),
        .areaAroundFace: ("גודל האזור סביב הפנים", "Area around the face"),
        .back: ("חזרה", "Back"),
        .blurNumber: ("טשטוש %d", "Blur %d"),
        .blurred: ("מטושטש", "Blurred"),
        .cancel: ("ביטול", "Cancel"),
        .cannotOpenVideo: ("לא ניתן לפתוח את הסרטון", "Can't open the video"),
        .checkingVideo: ("בודק את הסרטון…", "Checking the video…"),
        .chipsHint: ("הקש על פנים כדי לערוך אותן, ועל העין כדי לבטל או להחזיר את הטשטוש.", "Tap a face to edit it, and the eye to turn its blur off or back on."),
        .close: ("סגור", "Close"),
        .codec: ("קידוד", "Codec"),
        .delete: ("מחק", "Delete"),
        .deleteProjectMessage: ("יפונו %@. הסרטון המקורי לא יימחק.", "This frees %@. The original video isn't deleted."),
        .deleteProjectTitle: ("למחוק את הפרויקט?", "Delete the project?"),
        .done: ("סיום", "Done"),
        .endHere: ("סוף כאן", "End here"),
        .error: ("שגיאה", "Error"),
        .exportAction: ("ייצא", "Export"),
        .exportFailed: ("הייצוא נכשל. אפשר לנסות שוב.", "The export failed. You can try again."),
        .exportPrivacyFailed: ("לא הצלחנו להסיר מהסרטון את פרטי המיקום והמכשיר, ולכן הוא לא נשמר.", "The location and device details couldn't be removed from the video, so it wasn't saved."),
        .exportSoundKept: ("הסאונד נשמר.", "The sound is kept."),
        .exportTitle: ("ייצוא", "Export"),
        .exportWithoutBlurTitle: ("לייצא בלי טשטוש?", "Export without blur?"),
        .exporting: ("מייצא", "Exporting"),
        .faceNumber: ("פנים %d", "Face %d"),
        .faces: ("פנים", "Faces"),
        .facesCount: ("פנים: %d", "Faces: %d"),
        .findFaces: ("זהה פנים", "Find faces"),
        .findingFaces: ("מזהה פנים", "Finding faces"),
        .fromFiles: ("מהקבצים", "From Files"),
        .h264Hint: ("נפתח בכל מכשיר ואתר.", "Opens on every device and site."),
        .heroSubtitle: ("הפנים מזוהות ומטושטשות אוטומטית. אפשר לבדוק ולתקן לפני השמירה.", "Faces are found and blurred automatically. Check and fix before saving."),
        .heroTitle: ("טשטוש פנים בסרטון", "Blur faces in a video"),
        .hevcHint: ("קובץ קטן יותר באותה איכות. נתמך ברוב המכשירים החדשים.", "Smaller file at the same quality. Supported by most newer devices."),
        .keepScreenOn: ("השאר את המסך פתוח עד הסיום.", "Keep the screen on until it finishes."),
        .language: ("שפה", "Language"),
        .licFonts: ("גופנים", "Fonts"),
        .licLibraries: ("ספריות", "Libraries"),
        .licModels: ("מודלים", "Models"),
        .licencesIntro: ("המודלים, הספריות והגופנים ש-ONIT בנוי מהם.", "The models, libraries and fonts ONIT is made of."),
        .licencesTitle: ("רישיונות קוד פתוח", "Open-source licences"),
        .look: ("מראה", "Look"),
        .manyBlurs: ("%d טשטושים", "%d blurs"),
        .modeBlur: ("טשטוש", "Blur"),
        .modeCover: ("כיסוי", "Cover"),
        .modePixels: ("פיקסלים", "Pixels"),
        .modelMissing: ("מודל זיהוי הפנים חסר באפליקציה. התקן את האפליקציה מחדש.", "The face detection model is missing from the app. Reinstall the app."),
        .myProjects: ("הפרויקטים שלי", "My projects"),
        .newVideo: ("סרטון חדש", "New video"),
        .noBlurWarning: ("אין פנים מטושטשות בסרטון. הוא יישמר בלי טשטוש.", "No faces are blurred in this video. It will be saved without blur."),
        .noExportWithoutFaces: ("בלי זיהוי פנים אי אפשר לייצא את הסרטון.", "Without face detection the video can't be exported."),
        .noFacesFound: ("לא נמצאו פנים בסרטון.", "No faces found in this video."),
        .noProjects: ("עדיין אין פרויקטים. כל סרטון שתפתח נשמר כאן תוך כדי עריכה, ואפשר לחזור אליו ולהמשיך מאיפה שעצרת.", "No projects yet. Every video you open is saved here as you edit, so you can come back and pick up where you left off."),
        .onDeviceOnly: ("הכל מעובד על המכשיר. שום דבר לא עולה לרשת.", "Everything runs on your device. Nothing is uploaded."),
        .oneBlur: ("טשטוש אחד", "1 blur"),
        .originalSize: ("מקור (%@)", "Original (%@)"),
        .outlines: ("קווי מתאר", "Outlines"),
        .photosDenied: ("אין הרשאה לשמור בגלריה. אפשר לשתף את הסרטון.", "No permission to save to Photos. You can share the video instead."),
        .preparingModel: ("מכין את המודל…", "Preparing the model…"),
        .projectName: ("שם הפרויקט", "Project name"),
        .readWriteFailed: ("לא הצלחתי לקרוא או לכתוב את הקובץ. בדוק שיש מקום פנוי במכשיר ונסה שוב.", "Couldn't read or write the file. Check there's free space on the device and try again."),
        .redo: ("בצע שוב", "Redo"),
        .rename: ("שנה שם", "Rename"),
        .resolution: ("רזולוציה", "Resolution"),
        .savedToPhotos: ("הסרטון נשמר בגלריה.", "The video was saved to Photos."),
        .savingToPhotos: ("שומר בגלריה…", "Saving to Photos…"),
        .settings: ("הגדרות", "Settings"),
        .share: ("שתף", "Share"),
        .showMode: ("הצג", "Show"),
        .size: ("גודל", "Size"),
        .splitHere: ("פצל כאן", "Split here"),
        .splitHint: ("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש", "To split, move the playhead inside the blur"),
        .startHere: ("התחלה כאן", "Start here"),
        .strength: ("עוצמה", "Strength"),
        .tapToBlur: ("הקש על הסרטון במקום שצריך לטשטש", "Tap the video where it should be blurred"),
        .themeDark: ("כהה", "Dark"),
        .themeLight: ("בהיר", "Light"),
        .themeSystem: ("לפי המכשיר", "System"),
        .tryAgain: ("נסה שוב", "Try again"),
        .undo: ("בטל", "Undo"),
        .versionLine: ("גרסה %@", "Version %@"),
        .videoNeverLeaves: ("הסרטון לא עוזב את המכשיר.", "Your video never leaves the device."),
        .videoReady: ("הסרטון מוכן", "Your video is ready"),
        .visible: ("גלוי", "Visible"),
    ]
}
