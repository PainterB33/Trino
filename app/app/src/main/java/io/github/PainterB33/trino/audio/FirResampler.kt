package io.github.PainterB33.trino.audio

/**
 * FIR resampler 48000 -> 32000 Hz.
 *
 * Bit-compatible with `scipy.signal.resample_poly(x, up=2, down=3)`
 * (padtype='constant', the default): the 64-tap kernel is scipy's
 * `firwin(61, 1/3, window=('kaiser', 5.0)) * 2` prefixed with 3 zeros for
 * output centering, and output n accumulates the taps where
 * `3n + 33 - k` is a non-negative even index into the input. Verified
 * against scipy 1.16.3 and 1.18.1 to ~1e-16; the golden_expected.json
 * 48 kHz logits were produced with the same call, so the device path
 * matches the PC reference.
 */
object FirResampler {
    const val INPUT_SAMPLE_RATE = 48000
    const val OUTPUT_SAMPLE_RATE = 32000

    // scipy.signal.firwin(2*10*3+1, 1/3, window=('kaiser', 5.0)) * 2,
    // prefixed with n_pre_pad = 3 zeros (scipy resample_poly internals).
    private val KERNEL =
        doubleArrayOf(
            0.0,
            0.0,
            0.0,
            -9.546140859131745e-19,
            -0.0010151516204400626,
            -0.0014343230160234004,
            2.4726189615203979e-18,
            0.0025516618557684051,
            0.0032726515072552462,
            -4.6592733528873352e-18,
            -0.0051033804162974169,
            -0.0062423318154489534,
            7.4759309519541699e-18,
            0.0090528454027171065,
            0.010765494160140212,
            -1.0788973893400662e-17,
            -0.014934577187194219,
            -0.017458226288172275,
            1.4376117117414884e-17,
            0.023615272927065774,
            0.027381340622276935,
            -1.7947827624799044e-17,
            -0.036796976829950818,
            -0.042771659285938589,
            2.1181345287029621e-17,
            0.058682076817083838,
            0.069682677597445133,
            -2.3762382633972124e-17,
            -0.10365618370729074,
            -0.13252647755025165,
            2.542798328885923e-17,
            0.27310443028479531,
            0.55029544535786756,
            0.66707078236918482,
            0.55029544535786756,
            0.27310443028479531,
            2.542798328885923e-17,
            -0.13252647755025165,
            -0.10365618370729074,
            -2.3762382633972124e-17,
            0.069682677597445133,
            0.058682076817083838,
            2.1181345287029621e-17,
            -0.042771659285938589,
            -0.036796976829950818,
            -1.7947827624799044e-17,
            0.027381340622276935,
            0.023615272927065774,
            1.4376117117414884e-17,
            -0.017458226288172275,
            -0.014934577187194219,
            -1.0788973893400662e-17,
            0.010765494160140212,
            0.0090528454027171065,
            7.4759309519541699e-18,
            -0.0062423318154489534,
            -0.0051033804162974169,
            -4.6592733528873352e-18,
            0.0032726515072552462,
            0.0025516618557684051,
            2.4726189615203979e-18,
            -0.0014343230160234004,
            -0.0010151516204400626,
            -9.546140859131745e-19,
        )

    // (n_pre_remove = 11) * down = 33: output n reads the polyphase stream at 3n + 33.
    private const val PHASE_OFFSET = 33
    private const val DOWNSAMPLE = 3

    fun outputLength(inputLength: Int): Int {
        val doubled = inputLength * 2
        return doubled / DOWNSAMPLE + if (doubled % DOWNSAMPLE == 0) 0 else 1
    }

    fun resample48to32k(input: DoubleArray): DoubleArray {
        val nIn = input.size
        val nOut = outputLength(nIn)
        val out = DoubleArray(nOut)
        for (i in 0 until nOut) {
            val base = i * DOWNSAMPLE + PHASE_OFFSET
            var acc = 0.0
            for (k in KERNEL.indices) {
                val j = base - k
                if (j < 0) break
                if ((j and 1) == 0) {
                    val m = j shr 1
                    if (m < nIn) acc += KERNEL[k] * input[m]
                }
            }
            out[i] = acc
        }
        return out
    }
}
