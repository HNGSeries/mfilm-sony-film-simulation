# Languages

The app's texts are written in English in the code and looked up in the chosen language when drawn:
`Lang.t("Rewind")`, `Lang.f("Roll {0} of {1}", a, b)`. A language is one text file,
`app/assets/lang/<code>.txt`. English needs no file.

Settings > Language is "Auto" (the camera's language, if the app has it; English otherwise) or one language
by name. The launch log says what the camera reported: `language: ...` in `MFILM/MFILM.LOG`.

## A language file

```
# comment lines start with #
Rewind
กรอฟิล์ม

Roll {0} of {1}
ม้วน {0} จาก {1}
```

Pairs of lines, English first, a blank line between pairs. Keep `{0}`, `{1}` and `\n` (a line break) as they
are. Key names (ENTER, MOVIE, MENU, DOWN, UP, Fn) and film names stay as they are. The all-capitals form of a
text ("REWIND") is made from its pair, so it needs no line of its own.

## Change a translation

1. Edit the line in `app/assets/lang/<code>.txt`.
2. `python3 tools/i18n/check.py`: every file must show 0 missing and 0 problems.
3. Japanese, Chinese and Korean only: `python3 tools/i18n/build_fonts.py <folder with the source fonts>`.
   Those fonts carry only the characters the file uses.
4. Look at it: in `tools/ui-preview`,
   `mvn -q test -Dtest='RenderTest#languages' -Dlang=th,ja -DoutDir=/tmp/lang` draws every screen in those
   languages and prints a `SHRUNK` line for each text that had to be made smaller to fit. Below about 0.8
   it is worth a shorter wording.

## Add a language

1. Copy a file to `app/assets/lang/<code>.txt` and translate the second line of each pair.
2. Add the code, the language's own name and its font set at the END of `CODES`, `NAMES` and `FONTS` in
   `app/src/app/mfilm/sony/roll/Lang.java` (Settings keeps the choice as a place in that list).
3. The steps of "Change a translation".

The fonts have Latin (all of Barlow: Western and Central European, Turkish, Vietnamese), Cyrillic, Greek and
Thai, and the Japanese, Chinese and Korean characters in use. Android 2.3 on these cameras draws a text one
letter after another, without shaping: Thai is placed by `Lang.shapeThai`; scripts that need joining or
right-to-left order (Arabic, Persian, Hebrew, Hindi) cannot be drawn this way.

## The fonts

`build_fonts.py` builds `app/assets/fonts/MFilm-*.ttf` from Barlow, Sofia Sans, Prompt and Noto Sans
JP / SC / TC / KR (all SIL OFL 1.1; the static TTFs of Google Fonts). Its header lists the files it needs.
Notices: `app/assets/fonts/OFL.txt`, `THIRD_PARTY.md`.
