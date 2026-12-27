package com.example.voiceinputlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.example.voiceinputlab.ui.VoiceInputLabApp
import com.example.voiceinputlab.ui.theme.VoiceInputLabTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoiceInputLabTheme {
                VoiceInputLabApp()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppPreview() {
    VoiceInputLabTheme {
        VoiceInputLabApp()
    }
}
