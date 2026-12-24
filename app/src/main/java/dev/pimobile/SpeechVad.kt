package dev.pimobile

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Per-call Silero recurrent state. Only accessed from the microphone worker. */
internal class SpeechVad(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        val model = context.assets.open("silero.onnx").use { it.readBytes() }
        env.createSession(model, options)
    }
    private val window = FloatArray(64 + 512)
    private val state = FloatArray(2 * 128)

    fun probability(samples: ShortArray): Float {
        require(samples.size == 512)
        for (i in samples.indices) window[64+i] = samples[i] / 32768f
        OnnxTensor.createTensor(env, FloatBuffer.wrap(window), longArrayOf(1,576)).use { input ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2,1,128)).use { memory ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16000)), longArrayOf()).use { rate ->
                    session.run(mapOf("input" to input, "state" to memory, "sr" to rate)).use { result ->
                        (result[1] as OnnxTensor).floatBuffer.get(state)
                        window.copyInto(window, 0, 512, 576)
                        return (result[0] as OnnxTensor).floatBuffer.get()
                    }
                }
            }
        }
    }

    override fun close() = session.close()
}
