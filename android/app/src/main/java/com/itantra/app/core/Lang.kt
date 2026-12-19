package com.itantra.app.core

/**
 * The 11 supported languages: 10 Indian languages and English (always the last entry, so the ordinals of
 * the others, which travel in every packet, never change). [code] is used for the STT model folder (assets/stt/<code>) and the
 * Tiny Voca voice (<code>_f). [block] is the first code point of the script's Unicode block, used to
 * pack text into one byte per character on the wire (see [TextPack]).
 */
enum class Lang(
    val code: String,
    val english: String,
    val native: String,
    val block: Int,
    val sosText: String,
    val sampleText: String,
) {
    HI("hi", "Hindi", "हिन्दी", 0x0900,
        "मुझे मदद चाहिए। कृपया जल्दी आइए।",
        "नमस्ते, आप कैसे हैं? पानी बढ़ रहा है, हमें सुरक्षित जगह जाना होगा।"),
    BN("bn", "Bengali", "বাংলা", 0x0980,
        "আমার সাহায্য দরকার। দয়া করে তাড়াতাড়ি আসুন।",
        "নমস্কার, আপনি কেমন আছেন? জল বাড়ছে, আমাদের নিরাপদ জায়গায় যেতে হবে।"),
    MR("mr", "Marathi", "मराठी", 0x0900,
        "मला मदत हवी आहे. कृपया लवकर या.",
        "नमस्कार, तुम्ही कसे आहात? पाणी वाढत आहे, आपल्याला सुरक्षित ठिकाणी जायला हवे."),
    TE("te", "Telugu", "తెలుగు", 0x0C00,
        "నాకు సహాయం కావాలి. దయచేసి త్వరగా రండి.",
        "నమస్కారం, మీరు ఎలా ఉన్నారు? నీరు పెరుగుతోంది, మనం సురక్షిత ప్రదేశానికి వెళ్ళాలి."),
    TA("ta", "Tamil", "தமிழ்", 0x0B80,
        "எனக்கு உதவி தேவை. தயவுசெய்து விரைவாக வாருங்கள்.",
        "வணக்கம், நீங்கள் எப்படி இருக்கிறீர்கள்? தண்ணீர் உயர்கிறது, நாம் பாதுகாப்பான இடத்திற்கு செல்ல வேண்டும்."),
    GU("gu", "Gujarati", "ગુજરાતી", 0x0A80,
        "મને મદદની જરૂર છે. કૃપા કરીને જલ્દી આવો.",
        "નમસ્તે, તમે કેમ છો? પાણી વધી રહ્યું છે, આપણે સુરક્ષિત જગ્યાએ જવું પડશે."),
    UR("ur", "Urdu", "اردو", 0x0600,
        "مجھے مدد چاہیے۔ براہ کرم جلدی آئیں۔",
        "السلام علیکم، آپ کیسے ہیں؟ پانی بڑھ رہا ہے، ہمیں محفوظ جگہ جانا ہوگا۔"),
    KN("kn", "Kannada", "ಕನ್ನಡ", 0x0C80,
        "ನನಗೆ ಸಹಾಯ ಬೇಕು. ದಯವಿಟ್ಟು ಬೇಗ ಬನ್ನಿ.",
        "ನಮಸ್ಕಾರ, ನೀವು ಹೇಗಿದ್ದೀರಿ? ನೀರು ಏರುತ್ತಿದೆ, ನಾವು ಸುರಕ್ಷಿತ ಸ್ಥಳಕ್ಕೆ ಹೋಗಬೇಕು."),
    OR("or", "Odia", "ଓଡ଼ିଆ", 0x0B00,
        "ମୋତେ ସାହାଯ୍ୟ ଦରକାର। ଦୟାକରି ଶୀଘ୍ର ଆସନ୍ତୁ।",
        "ନମସ୍କାର, ଆପଣ କେମିତି ଅଛନ୍ତି? ପାଣି ବଢୁଛି, ଆମକୁ ସୁରକ୍ଷିତ ସ୍ଥାନକୁ ଯିବାକୁ ପଡିବ।"),
    ML("ml", "Malayalam", "മലയാളം", 0x0D00,
        "എനിക്ക് സഹായം വേണം. ദയവായി വേഗം വരൂ.",
        "നമസ്കാരം, സുഖമാണോ? വെള്ളം ഉയരുന്നു, നമ്മൾ സുരക്ഷിതമായ സ്ഥലത്തേക്ക് പോകണം."),
    EN("en", "English", "English", 0x0080,
        "I need help. Please come quickly.",
        "Hello, how are you? The water is rising, we must go to a safe place.");

    val isEnglish: Boolean get() = this == EN

    /**
     * Speech-to-text model folder. Every Shruti model also understands English (and English mixed into its own
     * language), so English has no model of its own: it uses the Hindi one.
     */
    val sttCode: String get() = if (this == EN) "hi" else code

    /** Tiny Voca voice: one female voice per Indian language; English is read by the Hindi voice. */
    val ttsVoice: String get() = if (this == EN) "hi" else code

    /**
     * The 128 code points packed into one byte each (see [TextPack]). Indic scripts: their own Unicode block.
     * Urdu letters spread over U+0600..U+06FF, so it gets an explicit alphabet of the letters it uses.
     */
    val alphabet: IntArray by lazy {
        if (code != "ur") IntArray(128) { block + it }
        else (
            (0x060C..0x060C) + (0x061B..0x061F) + (0x0621..0x0655) + (0x0660..0x0669) + (0x066A..0x066D) +
                listOf(0x0670, 0x0679, 0x067E, 0x0686, 0x0688, 0x0691, 0x0698, 0x06A9, 0x06AF, 0x06BA, 0x06BB, 0x06BE,
                    0x06C0, 0x06C1, 0x06C2, 0x06C3, 0x06CC, 0x06D2, 0x06D3, 0x06D4) + (0x06F0..0x06F9)
            ).distinct().take(128).toIntArray()
    }
    val alphabetIndex: Map<Int, Int> by lazy { alphabet.withIndex().associate { (i, cp) -> cp to i } }

    /** Hindi-rules languages in Tiny Voca cannot read digits. */
    val ttsReadsDigits: Boolean get() = this !in setOf(HI, MR, GU)

    companion object {
        fun fromCode(code: String?): Lang? = entries.firstOrNull { it.code == code }
        fun fromIndex(i: Int): Lang? = entries.getOrNull(i)

        /** The language a recognised [text] is written in: English when most letters are Latin, else [model]. */
        fun ofText(text: String, model: Lang): Lang {
            var latin = 0; var other = 0
            text.codePoints().forEach { cp ->
                if (Character.isLetter(cp)) { if (cp < 0x250) latin++ else other++ }
            }
            return if (latin > 0 && latin > other) EN else if (model == EN && other > 0) HI else model
        }
    }
}
