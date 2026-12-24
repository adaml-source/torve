package com.torve.android.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.transfer.QrScannerView
import com.torve.android.ui.transfer.decodeTvSignInQr

@Composable
internal fun TvSignInScanner(onCode: (String) -> Unit) {
    var rejected by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        QrScannerView(
            onQrDetected = onCode,
            decode = ::decodeTvSignInQr,
            onRejected = { rejected = true },
        )
        if (rejected) {
            Text(
                stringResource(R.string.tv_scan_wrong_code),
                modifier = Modifier.align(Alignment.BottomCenter)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
