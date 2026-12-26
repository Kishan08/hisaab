package app.hisaab.feature.scan

import app.hisaab.core.designsystem.component.HeroTile
import app.hisaab.navigation.floatingBarSpace
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import app.hisaab.core.designsystem.component.ScreenTitle
import app.hisaab.receipt.ReceiptPhotos
import app.hisaab.receipt.SharedReceipt
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ScanViewModel @Inject constructor(private val photos: ReceiptPhotos, private val receipt: SharedReceipt) : ViewModel() {
    /** Where the camera app should put the photo. */
    fun newPhoto(): Uri = photos.create()

    /** The camera was closed without a photo, but some camera apps leave a file behind. */
    fun discard(photo: Uri) = photos.delete(photo)

    /** The app shell opens the Add screen for it, as it does for an image shared by another app. */
    fun scan(image: Uri) = receipt.scan(image)
}

/** Take a photo with the phone's camera app, or pick an image. Neither needs a permission. */
@Composable
fun ScanScreen(viewModel: ScanViewModel = hiltViewModel()) {
    // Saved, because Android may close Hisaab while the camera is open.
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    var noCamera by remember { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        photo?.let { if (taken) viewModel.scan(it) else viewModel.discard(it) }
        photo = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(viewModel::scan) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = floatingBarSpace)) {
        ScreenTitle("Scan", modifier = Modifier.padding(top = 8.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroTile {
                Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Outlined.DocumentScanner, contentDescription = null, Modifier.size(72.dp))
                    Text(
                        "Scan a bill or a payment screenshot. Hisaab fills in the amount, date, shop and items for you to check before saving.",
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Button(
                onClick = {
                    val uri = viewModel.newPhoto()
                    photo = uri
                    try {
                        camera.launch(uri)
                    } catch (_: ActivityNotFoundException) {
                        photo = null
                        noCamera = true
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = MaterialTheme.shapes.large,
            ) {
                Icon(Icons.Outlined.PhotoCamera, contentDescription = null, Modifier.size(28.dp))
                Spacer(Modifier.size(12.dp))
                Text("Take photo", style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = MaterialTheme.shapes.large,
            ) {
                Icon(Icons.Outlined.Image, contentDescription = null, Modifier.size(28.dp))
                Spacer(Modifier.size(12.dp))
                Text("Choose image", style = MaterialTheme.typography.titleMedium)
            }
            if (noCamera) Text("No camera app found.", color = MaterialTheme.colorScheme.error)
            Text(
                "Read on this phone, without internet. The image isn't kept. Lay the bill flat, in good light, with all of it in the photo. " +
                    "You can also share an image to Hisaab from another app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
