package com.binoycherian.purespeed

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val PRIVACY_URL = "https://github.com/BinoyCherian/privacy-policies/blob/main/purespeed/privacy-policy.md"

/** Remembers, on this phone only, which version of the terms was accepted. Nothing is sent anywhere. */
internal object Terms {
    /** Raise this after an important change, so that everyone is asked again. */
    const val VERSION = 1
    private const val PREFS = "terms"
    private const val KEY = "accepted_version"

    private fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun accepted(context: Context) = preferences(context).getInt(KEY, 0) >= VERSION

    fun accept(context: Context) = preferences(context).edit().putInt(KEY, VERSION).apply()

    fun forget(context: Context) {
        preferences(context).edit().clear().commit()
    }
}

/** Shows [content] only once the terms have been accepted. */
@Composable
internal fun TermsGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var accepted by remember { mutableStateOf(Terms.accepted(context)) }
    if (accepted) {
        content()
        return
    }
    var reading by rememberSaveable { mutableStateOf(false) }
    if (reading) {
        TermsScreen(onBack = { reading = false })
        return
    }
    Surface(Modifier.fillMaxSize(), color = Night) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // At the bottom when it fits; scrolls in landscape or with large text.
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                verticalArrangement = Arrangement.Bottom
            ) {
                Column(
                    Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.terms_gate_title), fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.terms_gate_point), fontSize = 15.sp, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.terms_gate_body), color = Muted, fontSize = 14.sp,
                        textAlign = TextAlign.Center)
                    TextButton(onClick = { reading = true }) { Text(stringResource(R.string.terms_of_use)) }
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
                    }) { Text(stringResource(R.string.privacy_policy)) }
                    Button(
                        onClick = { Terms.accept(context); accepted = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        colors = ButtonDefaults.buttonColors(contentColor = Night)
                    ) { Text(stringResource(R.string.terms_accept), fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

/** The full terms: French for French, English otherwise. */
@Composable
internal fun TermsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val blocks = remember(context) {
        context.resources.openRawResource(R.raw.terms).bufferedReader().use { it.readText() }.trim().split("\n\n")
    }
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = Night) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(stringResource(R.string.terms_of_use), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                blocks.forEach { block ->
                    if (block.startsWith("## ")) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(block.substringBefore('\n').removePrefix("## "), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(block.substringAfter('\n'), fontSize = 14.sp, lineHeight = 21.sp)
                    } else Text(block, color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
}
