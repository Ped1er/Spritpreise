package de.local.spritpreise.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.core.content.FileProvider
import de.local.spritpreise.core.*
import de.local.spritpreise.data.*
import kotlinx.coroutines.CancellationException

/** Foto des Kassenbons im Eintragsfenster. [photo]: Name, null = keins; [busy]: wird gerade übernommen. Ausgelesen wird nichts. */
class Receipt(val add: @Composable () -> Unit, val busy: Boolean)
@Composable fun rememberReceipt(core: Core, photo: String?, onError: (String) -> Unit, set: (String?) -> Unit): Receipt { val ctx = LocalContext.current; var coming by rememberSaveable { mutableStateOf<String?>(null) }; var show by rememberSaveable { mutableStateOf(false) }
    // Übersteht Drehen: Nach einem Abbruch beginnt die Übernahme von vorn
    LaunchedEffect(coming) { val u = coming ?: return@LaunchedEffect; try { set(core.photos.add(Uri.parse(u))) } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(tr(S.photo_failed)) }; coming = null; core.photos.shot.delete() }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) coming = Uri.fromFile(core.photos.shot).toString() }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { u -> if (u != null) coming = u.toString() }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) coming = u.toString() }
    fun start(f: () -> Unit) { try { f() } catch (_: android.content.ActivityNotFoundException) { onError(tr(S.photo_no_app)) } catch (_: SecurityException) { onError(tr(S.photo_no_app)) } }
    return Receipt({ if (show && photo != null) Viewer(core, photo) { show = false } /* erst hier: Nach dem Drehen läge er sonst hinter dem Eintragsfenster */; val cs = MaterialTheme.colorScheme; var menu by remember { mutableStateOf(false) }
        if (coming != null) Row(verticalAlignment = Alignment.CenterVertically) { LoadingIndicator(Modifier.size(40.dp)); Spacer(Modifier.width(12.dp)); Text(tr(S.photo_busy)) }
        else if (photo != null) { val there = remember(photo) { core.photos.has(photo) }; val b by produceState<Bitmap?>(null, photo) { value = core.photos.load(photo, 200) }
            Surface({ if (there) show = true }, Modifier.fillMaxWidth(), shape = segment(0, 1), color = cs.surfaceContainerHighest) { Row(Modifier.padding(8.dp, 8.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLow), Alignment.Center) { b?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Ic(R.ic_receipt_long, tint = cs.onSurfaceVariant) }; Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(tr(S.photo)); Text(tr(if (there) S.photo_open else S.photo_missing), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                IconButton({ set(null) }, shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.photo_remove)) } } } }
        else Box { OutlinedButton({ menu = true }) { Ic(R.ic_receipt_long, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr(S.photo_add)) }
            DropdownMenu(menu, { menu = false }) { @Composable fun Item(t: Int, icon: Int, f: () -> Unit) = DropdownMenuItem({ Text(tr(t)) }, { menu = false; start(f) }, leadingIcon = { Ic(icon) })
                Item(S.photo_camera, R.ic_photo_camera) { camera.go(ctx, FileProvider.getUriForFile(ctx, "${ctx.packageName}.dateien", core.photos.shot)) }
                Item(S.photo_gallery, R.ic_image) { gallery.go(ctx, PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }; Item(S.photo_files, R.ic_folder) { files.go(ctx, arrayOf("image/*", "application/pdf")) } } }
    }, coming != null) }

/** Bildschirmfüllende Ansicht, mit zwei Fingern oder Doppeltipp vergrößerbar */
@Composable private fun Viewer(core: Core, photo: String, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) { val b by produceState<Bitmap?>(null, photo) { value = core.photos.load(photo, 2000) }; var zoom by remember { mutableFloatStateOf(1f) }; var shift by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 2.5f; shift = Offset.Zero }) }.pointerInput(Unit) { detectTransformGestures { _, pan, z, _ -> zoom = (zoom * z).coerceIn(1f, 6f); val x = size.width * (zoom - 1) / 2; val y = size.height * (zoom - 1) / 2; shift = (shift + pan).let { Offset(it.x.coerceIn(-x, x), it.y.coerceIn(-y, y)) } } }) {
        b?.let { Image(it.asImageBitmap(), tr(S.photo), Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y }) } ?: LoadingIndicator(Modifier.align(Alignment.Center))
        FilledTonalIconButton(onClose, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp), shapes = IconButtonDefaults.shapes()) { Ic(R.ic_close, tr(S.close)) } } }
