#!/usr/bin/env python3
"""Android 문자열·아이콘을 iOS 리소스로 옮긴다.

- framekit-ui, framekit-ui-image, framekit-ui-video, framekit-ui-motion, framekit-ui-audio, framekit의 strings.xml(13개 언어) → ios/FrameKit/Resources/Localizable.xcstrings
- framekit-ui, framekit-ui-motion, framekit-ui-audio의 벡터 아이콘(채움 경로만) → ios/FrameKit/Resources/Icons.xcassets (템플릿 렌더링)

Android 쪽 문자열이나 아이콘을 바꾼 뒤 다시 실행한다.
"""
import json
import os
import re
import xml.etree.ElementTree as ET

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
MODULES = ["framekit-ui", "framekit-ui-image", "framekit-ui-video", "framekit-ui-motion", "framekit-ui-audio", "framekit"]
ICON_MODULES = ["framekit-ui", "framekit-ui-motion", "framekit-ui-audio"]
OUT = os.path.join(ROOT, "ios", "FrameKit", "Resources")
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

# Android values 폴더 접미사 → iOS 언어 코드. 접미사 없는 values는 영어(원문).
LOCALES = {"": "en", "ko": "ko", "ja": "ja", "zh-rCN": "zh-Hans", "zh-rTW": "zh-Hant", "vi": "vi", "th": "th",
           "in": "id", "ru": "ru", "es": "es", "pt-rBR": "pt-BR", "fr": "fr", "de": "de"}


def android_text(element):
    text = "".join(element.itertext()).strip()
    if len(text) >= 2 and text[0] == '"' and text[-1] == '"':
        text = text[1:-1]
    text = text.replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n").replace("\\@", "@")
    # Android 서식 → Foundation 서식
    text = re.sub(r"%(\d+\$)?s", lambda m: "%" + (m.group(1) or "") + "@", text)
    text = re.sub(r"%(\d+\$)?d", lambda m: "%" + (m.group(1) or "") + "lld", text)
    return text


# iOS에서 뜻이 달라지는 문구. iOS는 WebP로 저장할 수 없고 HEIC를 쓴다.
IOS_REPLACEMENTS = {
    "cutout_description": [("WEBP", "HEIC"), ("WebP", "HEIC")],
    # iOS는 움직이는 WebP로 저장하지 않는다.
    "track_sound_mp4_only": [("GIF und WebP können", "GIF kann"), ("GIF and WebP can't", "GIF can't"), ("GIF y WebP no pueden", "GIF no puede"),
                             ("Les GIF et WebP", "Les GIF"), ("GIF e WebP não podem", "GIF não pode"), ("GIF и WebP не могут", "GIF не может"),
                             ("GIF dan WebP", "GIF"), ("GIF・WebP", "GIF"), ("GIF·WebP", "GIF"), ("GIF และ WebP", "GIF"), ("GIF và WebP", "GIF"),
                             ("GIF 和 WebP", "GIF")],
}

# iOS에 없는 기능(문서 펴기)을 말하는 문구를 iOS 전용 문구로 바꾼다.
IOS_OVERRIDES = {
    "chooser_pdf_body": {
        "en": "Save the photos as one PDF", "ko": "사진들을 PDF 하나로 저장해요", "ja": "写真をまとめて1つのPDFに保存します",
        "de": "Fotos als eine PDF-Datei speichern", "es": "Guarda las fotos en un solo PDF", "fr": "Enregistrer les photos dans un seul PDF",
        "id": "Simpan foto sebagai satu PDF", "pt-BR": "Salve as fotos em um único PDF", "ru": "Сохранить фото в один PDF",
        "th": "บันทึกรูปเป็น PDF ไฟล์เดียว", "vi": "Lưu các ảnh thành một tệp PDF", "zh-Hans": "将照片保存为一个 PDF",
        "zh-Hant": "將照片儲存為一個 PDF",
    },
    # 한도를 넘어 고른 항목 일부를 열지 않았다(iOS 진입점·편집기).
    "items_truncated": {
        "en": "Some items weren't opened because the limit was reached.", "ko": "최대 개수를 넘어 일부 항목은 열지 않았어요.",
        "ja": "上限を超えたため、一部の項目は開きませんでした。", "de": "Einige Elemente wurden nicht geöffnet, weil das Limit erreicht ist.",
        "es": "Algunos elementos no se abrieron porque se alcanzó el límite.", "fr": "Certains éléments n'ont pas été ouverts, car la limite est atteinte.",
        "id": "Beberapa item tidak dibuka karena batas sudah tercapai.", "pt-BR": "Alguns itens não foram abertos porque o limite foi atingido.",
        "ru": "Некоторые элементы не открыты: достигнут предел.", "th": "บางรายการไม่ได้เปิดเพราะถึงจำนวนสูงสุดแล้ว",
        "vi": "Một số mục không được mở vì đã đạt giới hạn.", "zh-Hans": "已达到上限，部分项目未打开。", "zh-Hant": "已達上限，部分項目未開啟。",
    },
    # 음성 편집기의 5초 앞뒤 이동 단추 이름(VoiceOver).
    "audio_skip_back": {
        "en": "Back 5 seconds", "ko": "5초 뒤로", "ja": "5秒戻る", "de": "5 Sekunden zurück", "es": "Retroceder 5 segundos",
        "fr": "Reculer de 5 secondes", "id": "Mundur 5 detik", "pt-BR": "Voltar 5 segundos", "ru": "Назад на 5 секунд",
        "th": "ย้อนกลับ 5 วินาที", "vi": "Lùi lại 5 giây", "zh-Hans": "后退 5 秒", "zh-Hant": "倒退 5 秒",
    },
    "audio_skip_forward": {
        "en": "Forward 5 seconds", "ko": "5초 앞으로", "ja": "5秒進む", "de": "5 Sekunden vor", "es": "Avanzar 5 segundos",
        "fr": "Avancer de 5 secondes", "id": "Maju 5 detik", "pt-BR": "Avançar 5 segundos", "ru": "Вперёд на 5 секунд",
        "th": "ข้ามไปข้างหน้า 5 วินาที", "vi": "Tua tới 5 giây", "zh-Hans": "前进 5 秒", "zh-Hant": "快轉 5 秒",
    },
}


def read_strings():
    table = {}
    for module in MODULES:
        res = os.path.join(ROOT, module, "src", "main", "res")
        for suffix, lang in LOCALES.items():
            path = os.path.join(res, "values" + ("-" + suffix if suffix else ""), "strings.xml")
            if not os.path.exists(path):
                continue
            for element in ET.parse(path).getroot():
                name = element.get("name")
                if not name or element.get("translatable") == "false" and lang != "en":
                    continue
                key = name.removeprefix("framekit_")
                if element.tag == "string":
                    value = android_text(element)
                    for old, new in IOS_REPLACEMENTS.get(key, []):
                        value = value.replace(old, new)
                    table.setdefault(key, {})[lang] = {"stringUnit": {"state": "translated", "value": value}}
                elif element.tag == "plurals":
                    forms = {}
                    for item in element:
                        forms[item.get("quantity")] = {"stringUnit": {"state": "translated", "value": android_text(item)}}
                    if "other" in forms:
                        table.setdefault(key, {})[lang] = {"variations": {"plural": forms}}
    for key, values in IOS_OVERRIDES.items():
        for lang, value in values.items():
            table.setdefault(key, {})[lang] = {"stringUnit": {"state": "translated", "value": value}}
    return table


def write_strings():
    table = read_strings()
    catalog = {"sourceLanguage": "en", "version": "1.0", "strings": {
        key: {"extractionState": "manual", "localizations": dict(sorted(locs.items()))}
        for key, locs in sorted(table.items())
    }}
    with open(os.path.join(OUT, "Localizable.xcstrings"), "w", encoding="utf-8") as f:
        json.dump(catalog, f, ensure_ascii=False, indent=2, sort_keys=False)
        f.write("\n")
    return len(table)


def write_icons():
    assets = os.path.join(OUT, "Icons.xcassets")
    os.makedirs(assets, exist_ok=True)
    with open(os.path.join(assets, "Contents.json"), "w") as f:
        json.dump({"info": {"author": "xcode", "version": 1}}, f, indent=2)
    count = 0
    files = sorted((name, os.path.join(ROOT, module, "src", "main", "res", "drawable"))
                   for module in ICON_MODULES for name in os.listdir(os.path.join(ROOT, module, "src", "main", "res", "drawable")))
    for name, drawables in files:
        if not (name.startswith("framekit_ic_") and name.endswith(".xml")):
            continue
        root = ET.parse(os.path.join(drawables, name)).getroot()
        if root.tag != "vector":
            continue
        vw = root.get(ANDROID_NS + "viewportWidth")
        vh = root.get(ANDROID_NS + "viewportHeight")
        paths = []
        for path in root.iter("path"):
            data = path.get(ANDROID_NS + "pathData")
            rule = "evenodd" if path.get(ANDROID_NS + "fillType") == "evenOdd" else "nonzero"
            fill_alpha = path.get(ANDROID_NS + "fillAlpha", "1")
            stroke_alpha = path.get(ANDROID_NS + "strokeAlpha", "1")
            if path.get(ANDROID_NS + "strokeColor") is not None:
                width = path.get(ANDROID_NS + "strokeWidth", "1")
                cap = path.get(ANDROID_NS + "strokeLineCap", "butt")
                join = path.get(ANDROID_NS + "strokeLineJoin", "miter")
                paths.append(f'<path d="{data}" fill="none" stroke="#000" stroke-width="{width}" '
                             f'stroke-linecap="{cap}" stroke-linejoin="{join}" stroke-opacity="{stroke_alpha}"/>')
            else:
                paths.append(f'<path d="{data}" fill="#000" fill-rule="{rule}" fill-opacity="{fill_alpha}"/>')
        icon = name.removeprefix("framekit_ic_").removesuffix(".xml")
        folder = os.path.join(assets, f"fk_{icon}.imageset")
        os.makedirs(folder, exist_ok=True)
        svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{vw}" height="{vh}" viewBox="0 0 {vw} {vh}">'
               + "".join(paths) + "</svg>\n")
        with open(os.path.join(folder, f"fk_{icon}.svg"), "w") as f:
            f.write(svg)
        with open(os.path.join(folder, "Contents.json"), "w") as f:
            json.dump({"images": [{"filename": f"fk_{icon}.svg", "idiom": "universal"}],
                       "info": {"author": "xcode", "version": 1},
                       "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"}},
                      f, indent=2)
        count += 1
    return count


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    print(f"strings: {write_strings()}, icons: {write_icons()}")
