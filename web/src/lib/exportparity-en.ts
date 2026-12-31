// The English of the export's privacy gates and HDR note (the web app is written in Hebrew, English is
// looked up by the Hebrew text: see i18n.ts). The wording is the Android app's English.kt, except the HDR notes (web only).
import { addEnglish } from '../i18n'

addEnglish({
  'אין טשטוש פעיל: הפנים בסרטון לא יטושטשו.': 'No blur is on: the faces in the video will not be blurred.',
  'הפנים בסרטון לא נסרקו: רק הטשטושים שהוספת יטושטשו.': "The faces in the video weren't searched for: only the blurs you added will be applied.",
  'הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.': "The people background isn't ready: find the people in the Background tab first, or turn the background off.",
  'הרקע של האנשים עדיין לא מוכן, ולכן הסרטון לא נשמר. זהה את האנשים או כבה את הרקע ונסה שוב.': "The people background isn't ready, so the video was not saved. Find the people or turn the background off, then try again.",
  'כמו שנאמר': 'As spoken',
  'שתיהן': 'Both',
  'פנים אחת': '1 face',
  'מתקדם': 'Advanced',
  'כתוביות בסרטון': 'Subtitles in the video',
  'הסרטון לא יישמר, רק הסאונד שלו.': 'The video is not saved, only its sound.',
  'סרטון HDR יומר לצבעים רגילים.': 'An HDR video is converted to standard colors.',
  'פנים אחת מטושטשת': '1 face blurred',
  '%d פנים מטושטשות': '%d faces blurred',
  '1 גלויה': '1 visible',
  '%d גלויות': '%d visible',
  '%d פנים': '%d faces',
  // The web cannot keep HDR (the picture is drawn in standard colors before it is encoded): it says so, before and after.
  'הסרטון המקורי הוא HDR, ויוצא ב-SDR (צבעים רגילים): הצבעים עלולים להיראות אחרת.': 'The original is HDR and was exported in SDR (standard colors): the colors may look different.',
})
