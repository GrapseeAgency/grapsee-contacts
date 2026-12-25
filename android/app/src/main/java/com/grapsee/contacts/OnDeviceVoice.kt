package com.grapsee.contacts

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

internal data class VoiceControl(val listening:Boolean, val startOrStop:()->Unit)
private fun owner(context:Context):LifecycleOwner? = when {
    context is LifecycleOwner -> context
    context is ContextWrapper && context.baseContext !== context -> owner(context.baseContext)
    else -> null
}

/** Only the OS's specifically on-device recognition service. No network recognizer fallback. */
@Composable internal fun rememberOnDeviceVoice(result:(String)->Unit,notice:(String)->Unit): VoiceControl {
    val ctx = LocalContext.current
    val onResult by rememberUpdatedState(result)
    val onNotice by rememberUpdatedState(notice)
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var listening by remember { mutableStateOf(false) }
    fun stop() {
        val active = recognizer
        recognizer = null
        listening = false
        active?.cancel()
        active?.destroy()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) onNotice("Microphone access allowed. Tap the microphone to start on-device voice search.")
        else onNotice("Microphone access is off. You can still type your search.")
    }
    DisposableEffect(ctx) {
        val lifecycle = owner(ctx)?.lifecycle
        val observer = LifecycleEventObserver { _,event -> if(event == Lifecycle.Event.ON_PAUSE) stop() }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer);stop() }
    }
    return VoiceControl(listening) {
        if(listening) stop()
        else if(Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            onNotice("On-device voice search is not available here. Type your search instead.")
        } else if(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            try {
                val active = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                recognizer = active
                active.setRecognitionListener(object:RecognitionListener {
                    override fun onReadyForSpeech(params:Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB:Float) {}
                    override fun onBufferReceived(buffer:ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error:Int) {
                        if(recognizer===active) { stop(); onNotice("Voice search could not finish on this device. Please type your search.") }
                    }
                    override fun onResults(results:Bundle?) {
                        if(recognizer===active) {
                            val words=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                            stop()
                            if(!words.isNullOrBlank()) onResult(words)
                        }
                    }
                    override fun onPartialResults(partialResults:Bundle?) {}
                    override fun onEvent(eventType:Int,params:Bundle?) {}
                })
                listening=true
                active.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1))
            } catch (_:Exception) {
                stop();onNotice("On-device voice search is not available here. Type your search instead.")
            }
        }
    }
}
