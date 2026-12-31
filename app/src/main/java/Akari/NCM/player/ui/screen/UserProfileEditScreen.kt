package Akari.NCM.player.ui.screen

import Akari.NCM.player.R
import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.UserProfile
import Akari.NCM.player.core.UserProfileValidator
import Akari.NCM.player.core.VipTier
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.ui.component.ImageCropDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Female
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Male
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通用用户头像渲染组件：
 * - 支持远程 HTTP/HTTPS URL、本地自定义访客头像文件路径 / URI、以及默认访客头像资源 ([R.drawable.default_guest_avatar])。
 * - 本地文件自动附加文件修改时间作为缓存键，避免覆盖写入 `guest_avatar.jpg` 后 Coil 显示旧缓存。
 */
@Composable
fun UserAvatarImage(
    avatarUrl: String,
    contentDescription: String = "用户头像",
    modifier: Modifier = Modifier,
    fallbackResId: Int = R.drawable.default_guest_avatar,
    cacheBustKey: Any? = null
) {
    val context = LocalContext.current
    val trimmed = avatarUrl.trim()

    if (trimmed.isEmpty()) {
        Image(
            painter = painterResource(id = fallbackResId),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = ContentScale.Crop
        )
        return
    }

    val isRemote = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    val isContentUri = trimmed.startsWith("content://", ignoreCase = true)

    if (isRemote || isContentUri) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(trimmed)
                .crossfade(true)
                .build(),
            contentDescription = contentDescription,
            placeholder = painterResource(id = fallbackResId),
            error = painterResource(id = fallbackResId),
            fallback = painterResource(id = fallbackResId),
            modifier = modifier,
            contentScale = ContentScale.Crop
        )
    } else {
        val localFile = remember(trimmed) { File(trimmed.removePrefix("file://")) }
        if (localFile.exists() && localFile.isFile) {
            val fileStamp = localFile.lastModified()
            val request = remember(localFile.absolutePath, fileStamp, cacheBustKey) {
                ImageRequest.Builder(context)
                    .data(localFile)
                    .memoryCacheKey("${localFile.absolutePath}:$fileStamp:$cacheBustKey")
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                placeholder = painterResource(id = fallbackResId),
                error = painterResource(id = fallbackResId),
                fallback = painterResource(id = fallbackResId),
                modifier = modifier,
                contentScale = ContentScale.Crop
            )
        } else {
            Image(
                painter = painterResource(id = fallbackResId),
                contentDescription = contentDescription,
                modifier = modifier,
                contentScale = ContentScale.Crop
            )
        }
    }
}

/**
 * 个人资料详情浏览与修改弹窗（Material3 Expressive 风格）。
 * - 登录态：展示完整网易云个人信息（头像、昵称、简介、性别、UID、等级、VIP、关注/粉丝、听歌数、云村天数、生日），
 *   并支持更换头像（NOS 上传绑定）与修改昵称/简介/性别（提交后重新拉取网易云确认）。
 * - 未登录态：展示并允许修改全部本地访客预设资料（头像、昵称、简介、性别），持久化存储于本地。
 */
@Composable
fun UserProfileEditDialog(
    sessionManager: UserSessionManager,
    ncmApi: NcmApi,
    onDismiss: () -> Unit,
    onOpenLogin: (() -> Unit)? = null,
    onLogout: (() -> Unit)? = null
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .heightIn(max = 760.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            UserProfileEditContent(
                sessionManager = sessionManager,
                ncmApi = ncmApi,
                onDismiss = onDismiss,
                onOpenLogin = onOpenLogin,
                onLogout = onLogout
            )
        }
    }
}

/**
 * 个人资料详情浏览与修改底部抽屉（ModalBottomSheet 版本，与 [UserProfileEditDialog] 共享完整功能）。
 */
@Composable
fun UserProfileEditSheet(
    sessionManager: UserSessionManager,
    ncmApi: NcmApi,
    onDismiss: () -> Unit,
    onOpenLogin: (() -> Unit)? = null,
    onLogout: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect()
        UserProfileEditContent(
            sessionManager = sessionManager,
            ncmApi = ncmApi,
            onDismiss = onDismiss,
            onOpenLogin = onOpenLogin,
            onLogout = onLogout,
            modifier = Modifier.navigationBarsPadding()
        )
    }
}

@Composable
private fun UserProfileEditContent(
    sessionManager: UserSessionManager,
    ncmApi: NcmApi,
    onDismiss: () -> Unit,
    onOpenLogin: (() -> Unit)? = null,
    onLogout: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val cookie by sessionManager.cookieState.collectAsState()
    val loggedInProfile by sessionManager.userProfileState.collectAsState()
    val guestProfile by sessionManager.guestProfileState.collectAsState()
    val isLoggedIn = remember(cookie) { sessionManager.isLoggedIn() }

    val activeProfile = remember(isLoggedIn, loggedInProfile, guestProfile) {
        if (isLoggedIn) (loggedInProfile ?: guestProfile) else guestProfile
    }

    var nicknameInput by remember(isLoggedIn, activeProfile.userId) { mutableStateOf(activeProfile.nickname) }
    var signatureInput by remember(isLoggedIn, activeProfile.userId) { mutableStateOf(activeProfile.signature) }
    var genderInput by remember(isLoggedIn, activeProfile.userId) { mutableIntStateOf(activeProfile.gender) }
    var hasLocalFormEdits by remember(isLoggedIn, activeProfile.userId) { mutableStateOf(false) }

    var pendingAvatarBytes by remember(isLoggedIn, activeProfile.userId) { mutableStateOf<ByteArray?>(null) }
    var pendingCropAvatarUri by remember(isLoggedIn, activeProfile.userId) { mutableStateOf<Uri?>(null) }
    var pendingResetGuestAvatar by remember(isLoggedIn, activeProfile.userId) { mutableStateOf(false) }
    var avatarCacheBust by remember { mutableIntStateOf(0) }

    var isRefreshing by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isProcessingImage by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    // 当云端资料刷新且用户尚未手动编辑表单时，自动同步最新字段
    LaunchedEffect(activeProfile) {
        if (!hasLocalFormEdits) {
            nicknameInput = activeProfile.nickname
            signatureInput = activeProfile.signature
            genderInput = activeProfile.gender
        }
    }

    // 登录状态下打开弹窗时主动拉取最新网易云详细资料（等级、听歌数、关注/粉丝、云村天数、性别等）
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            isRefreshing = true
            runCatching { ncmApi.getUserProfile() }
            isRefreshing = false
        }
    }

    val pendingAvatarPreview = remember(pendingAvatarBytes) {
        pendingAvatarBytes?.let { bytes ->
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            errorMessage = null
            successMessage = null
            pendingCropAvatarUri = uri
        }
    }

    pendingCropAvatarUri?.let { cropUri ->
        ImageCropDialog(
            imageUri = cropUri,
            title = "裁切头像",
            isCircularCrop = true,
            targetSizePx = 512,
            onDismiss = { pendingCropAvatarUri = null },
            onCropped = { croppedBytes ->
                pendingAvatarBytes = croppedBytes
                pendingResetGuestAvatar = false
                pendingCropAvatarUri = null
            }
        )
    }

    val nicknameValidation = remember(nicknameInput) {
        UserProfileValidator.validateNickname(nicknameInput)
    }
    val nicknameChanged = nicknameInput != activeProfile.nickname
    val signatureChanged = signatureInput != activeProfile.signature
    val genderChanged = genderInput != activeProfile.gender
    val avatarChanged = pendingAvatarBytes != null || (!isLoggedIn && pendingResetGuestAvatar)
    val hasAnyChanges = nicknameChanged || signatureChanged || genderChanged || avatarChanged
    val nicknameBlocksSave = (nicknameChanged || nicknameInput.isBlank()) && !nicknameValidation.isValid

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        // 顶部标题栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isLoggedIn) "个人资料" else "本地访客资料",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isLoggedIn) "查看并同步修改网易云个人资料" else "未登录状态下可自由自定义本地资料",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isLoggedIn) {
                IconButton(
                    onClick = {
                        if (!isRefreshing && !isSaving) {
                            scope.launch {
                                isRefreshing = true
                                errorMessage = null
                                val refreshed = runCatching { ncmApi.getUserProfile() }.getOrNull()
                                isRefreshing = false
                                if (refreshed != null) {
                                    if (!hasLocalFormEdits) {
                                        nicknameInput = refreshed.nickname
                                        signatureInput = refreshed.signature
                                        genderInput = refreshed.gender
                                    }
                                    Toast.makeText(context, "已刷新网易云资料", Toast.LENGTH_SHORT).show()
                                } else {
                                    errorMessage = "刷新网易云资料失败，请检查网络连接"
                                }
                            }
                        }
                    },
                    enabled = !isRefreshing && !isSaving
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新资料"
                        )
                    }
                }
            }
            IconButton(onClick = onDismiss, enabled = !isSaving) {
                Icon(imageVector = Icons.Rounded.Close, contentDescription = "关闭")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 主体滚动区域
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 顶部个人卡片（背景、头像更换、昵称与徽章）
            ProfileHeaderBannerCard(
                profile = activeProfile,
                isLoggedIn = isLoggedIn,
                pendingAvatarPreview = pendingAvatarPreview,
                pendingResetGuestAvatar = pendingResetGuestAvatar,
                avatarCacheBust = avatarCacheBust,
                isProcessingImage = isProcessingImage,
                isBusy = isSaving,
                onPickAvatar = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onCancelPendingAvatar = {
                    pendingAvatarBytes = null
                    pendingResetGuestAvatar = false
                },
                onResetGuestAvatar = if (!isLoggedIn && (activeProfile.avatarUrl.isNotBlank() || pendingAvatarBytes != null)) {
                    {
                        pendingAvatarBytes = null
                        pendingResetGuestAvatar = true
                    }
                } else null
            )

            // 登录态展示更多网易云个人信息详情（UID / 等级 / 关注 / 粉丝 / 听歌数 / 云村天数 / 生日）
            if (isLoggedIn) {
                NeteaseProfileDetailCard(profile = activeProfile)
            } else if (onOpenLogin != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "登录网易云后可同步云端歌单、红心与个人资料",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                onDismiss()
                                onOpenLogin()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Login,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("去登录", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 资料编辑表单卡片
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "编辑资料",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    // 昵称输入与实时校验
                    OutlinedTextField(
                        value = nicknameInput,
                        onValueChange = { next ->
                            val capped = next.take(UserProfileValidator.MAX_NICKNAME_LENGTH)
                            if (capped != nicknameInput) {
                                nicknameInput = capped
                                hasLocalFormEdits = true
                                errorMessage = null
                                successMessage = null
                            }
                        },
                        label = { Text("昵称") },
                        singleLine = true,
                        enabled = !isSaving,
                        isError = nicknameBlocksSave,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            Text(
                                text = "${nicknameInput.length}/${UserProfileValidator.MAX_NICKNAME_LENGTH}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (nicknameBlocksSave) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        },
                        supportingText = {
                            val hintText = when {
                                nicknameBlocksSave -> nicknameValidation.errorMessage ?: "昵称格式不符合要求"
                                !nicknameChanged && !nicknameValidation.isValid ->
                                    "当前昵称保留；修改需 2-24 位中英文、数字、-、_"
                                else -> "2-24 位中文、字母、数字、-、_"
                            }
                            Text(
                                text = hintText,
                                minLines = 1,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 性别选择器（保密 / 男 / 女）
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "性别",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val genderOptions = listOf(
                            Triple(UserProfile.GENDER_SECRET, "保密", Icons.Rounded.VisibilityOff),
                            Triple(UserProfile.GENDER_MALE, "男", Icons.Rounded.Male),
                            Triple(UserProfile.GENDER_FEMALE, "女", Icons.Rounded.Female)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            genderOptions.forEach { (code, label, icon) ->
                                val selected = genderInput == code
                                Surface(
                                    onClick = {
                                        if (!isSaving) {
                                            genderInput = code
                                            hasLocalFormEdits = true
                                            errorMessage = null
                                            successMessage = null
                                        }
                                    },
                                    enabled = !isSaving,
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 42.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 个人简介（多行输入）
                    OutlinedTextField(
                        value = signatureInput,
                        onValueChange = { next ->
                            if (next.length <= UserProfileValidator.MAX_SIGNATURE_LENGTH) {
                                signatureInput = next
                                hasLocalFormEdits = true
                                errorMessage = null
                                successMessage = null
                            }
                        },
                        label = { Text("个人简介") },
                        placeholder = { Text("写点什么介绍一下自己吧...") },
                        enabled = !isSaving,
                        minLines = 2,
                        maxLines = 4,
                        supportingText = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Text("${signatureInput.length}/${UserProfileValidator.MAX_SIGNATURE_LENGTH}")
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 错误 / 成功内联状态提示条
            AnimatedVisibility(
                visible = !errorMessage.isNullOrBlank(),
                enter = fadeIn(tween(240)) + expandVertically(tween(240, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(200)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !successMessage.isNullOrBlank(),
                enter = fadeIn(tween(240)) + expandVertically(tween(240, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(200)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = successMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 底部操作栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isLoggedIn && onLogout != null) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onLogout()
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("退出登录")
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            FilledTonalButton(
                onClick = onDismiss,
                enabled = !isSaving,
                shapes = ButtonDefaults.shapes()
            ) {
                Text("关闭")
            }

            Button(
                onClick = {
                    if (nicknameBlocksSave) {
                        errorMessage = nicknameValidation.errorMessage ?: "昵称格式不符合要求"
                        return@Button
                    }
                    scope.launch {
                        isSaving = true
                        errorMessage = null
                        successMessage = null

                        if (isLoggedIn) {
                            // 1) 若更换了头像，先上传并绑定到网易云
                            val avatarToUpload = pendingAvatarBytes
                            if (avatarToUpload != null) {
                                val uploadRes = ncmApi.uploadUserAvatar(avatarToUpload, "avatar.jpg")
                                if (uploadRes.isFailure) {
                                    isSaving = false
                                    val msg = uploadRes.exceptionOrNull()?.message ?: "上传头像失败"
                                    errorMessage = "头像更新失败：$msg"
                                    Toast.makeText(context, errorMessage, Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                pendingAvatarBytes = null
                            }

                            // 2) 若文字资料发生变更，提交网易云并重新拉取确认
                            if (nicknameChanged || signatureChanged || genderChanged) {
                                val updateRes = ncmApi.updateUserProfile(
                                    nickname = nicknameInput,
                                    signature = signatureInput,
                                    gender = genderInput,
                                    birthday = activeProfile.birthday,
                                    province = activeProfile.province,
                                    city = activeProfile.city
                                )
                                if (updateRes.isFailure) {
                                    isSaving = false
                                    val msg = updateRes.exceptionOrNull()?.message ?: "更新个人资料失败"
                                    errorMessage = msg
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                            }

                            hasLocalFormEdits = false
                            isSaving = false
                            successMessage = "已保存并同步至网易云"
                            Toast.makeText(context, "个人资料已更新并同步至网易云", Toast.LENGTH_SHORT).show()
                        } else {
                            // 未登录：保存到本地访客资料
                            val localBytes = pendingAvatarBytes
                            if (localBytes != null) {
                                val savedPath = withContext(Dispatchers.IO) {
                                    sessionManager.saveGuestAvatarBytes(localBytes)
                                }
                                if (savedPath == null) {
                                    isSaving = false
                                    errorMessage = "保存本地头像文件失败"
                                    return@launch
                                }
                                pendingAvatarBytes = null
                                avatarCacheBust++
                            } else if (pendingResetGuestAvatar) {
                                withContext(Dispatchers.IO) {
                                    sessionManager.resetGuestAvatar()
                                }
                                pendingResetGuestAvatar = false
                                avatarCacheBust++
                            }

                            sessionManager.updateGuestProfile(
                                nickname = nicknameInput,
                                signature = signatureInput,
                                gender = genderInput
                            )
                            hasLocalFormEdits = false
                            isSaving = false
                            successMessage = "本地访客资料已保存"
                            Toast.makeText(context, "本地资料已保存", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = !isSaving && !isProcessingImage && hasAnyChanges && !nicknameBlocksSave,
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("保存中...")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("保存修改", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ProfileHeaderBannerCard(
    profile: UserProfile,
    isLoggedIn: Boolean,
    pendingAvatarPreview: androidx.compose.ui.graphics.ImageBitmap?,
    pendingResetGuestAvatar: Boolean,
    avatarCacheBust: Int,
    isProcessingImage: Boolean,
    isBusy: Boolean,
    onPickAvatar: () -> Unit,
    onCancelPendingAvatar: () -> Unit,
    onResetGuestAvatar: (() -> Unit)?
) {
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = surfaceContainer
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 可选云端背景图（带渐变遮罩）
            if (isLoggedIn && profile.backgroundUrl.isNotBlank()) {
                AsyncImage(
                    model = profile.backgroundUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .matchParentSize(),
                    contentScale = ContentScale.Crop,
                    alpha = 0.22f
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                primaryContainer.copy(alpha = 0.45f),
                                surfaceContainer.copy(alpha = 0.92f)
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 头像 + 相机角标
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clickable(enabled = !isBusy && !isProcessingImage, onClick = onPickAvatar),
                    contentAlignment = Alignment.Center
                ) {
                    val avatarModifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)

                    when {
                        pendingAvatarPreview != null -> {
                            Image(
                                bitmap = pendingAvatarPreview,
                                contentDescription = "待保存头像预览",
                                modifier = avatarModifier,
                                contentScale = ContentScale.Crop
                            )
                        }
                        pendingResetGuestAvatar -> {
                            Image(
                                painter = painterResource(id = R.drawable.default_guest_avatar),
                                contentDescription = "默认访客头像",
                                modifier = avatarModifier,
                                contentScale = ContentScale.Crop
                            )
                        }
                        else -> {
                            UserAvatarImage(
                                avatarUrl = profile.avatarUrl,
                                contentDescription = "用户头像",
                                modifier = avatarModifier,
                                cacheBustKey = avatarCacheBust
                            )
                        }
                    }

                    // 右下角更换头像按钮
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(30.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isProcessingImage) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = "更换头像",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 昵称与 VIP / 访客徽章
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = profile.nickname.ifBlank { UserSessionManager.DEFAULT_GUEST_NICKNAME },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    if (isLoggedIn) {
                        if (profile.vipTier != VipTier.NONE) {
                            val badge = if (profile.redVipLevel > 0) {
                                "${profile.vipTier.badgeText} · Lv.${profile.redVipLevel}"
                            } else {
                                profile.vipTier.badgeText
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "本地访客",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 头像快捷操作提示
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onPickAvatar,
                        enabled = !isBusy && !isProcessingImage,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (pendingAvatarPreview != null) "重新选择头像" else "点击更换头像",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    if (pendingAvatarPreview != null || pendingResetGuestAvatar) {
                        TextButton(
                            onClick = onCancelPendingAvatar,
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text("撤销头像改动", style = MaterialTheme.typography.labelMedium)
                        }
                    } else if (onResetGuestAvatar != null) {
                        TextButton(
                            onClick = onResetGuestAvatar,
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("恢复默认头像", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeteaseProfileDetailCard(profile: UserProfile) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "网易云账号信息",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (profile.level > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = "Lv.${profile.level}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // 统计指标三联卡片：关注 / 粉丝 / 累计听歌
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProfileStatTile(
                    label = "关注",
                    value = profile.follows.toString(),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "粉丝",
                    value = profile.followeds.toString(),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "累计听歌",
                    value = "${profile.listenSongs} 首",
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            // 账号元信息行：UID / 性别 / 云村天数 / 生日
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfileMetaRow(label = "用户 UID", value = profile.userId.toString())
                ProfileMetaRow(label = "性别", value = profile.genderLabel)
                if (profile.createDays > 0) {
                    ProfileMetaRow(label = "云村村龄", value = "第 ${profile.createDays} 天")
                }
                if (profile.birthday > 0L) {
                    val formattedBirthday = remember(profile.birthday) {
                        runCatching {
                            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(profile.birthday))
                        }.getOrDefault("")
                    }
                    if (formattedBirthday.isNotBlank()) {
                        ProfileMetaRow(label = "生日", value = formattedBirthday)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ProfileMetaRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * 读取用户选择的图片 Uri，执行防 OOM 采样解码、居中正方形裁剪、缩放至 [targetSizePx] 并压缩为 JPEG 字节数组。
 */
internal fun processAvatarUriToSquareJpeg(
    context: Context,
    uri: Uri,
    targetSizePx: Int = 512,
    jpegQuality: Int = 90
): ByteArray? {
    var decodedBitmap: Bitmap? = null
    var croppedBitmap: Bitmap? = null
    var scaledBitmap: Bitmap? = null
    return try {
        decodedBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val minSide = minOf(info.size.width, info.size.height)
                if (minSide > targetSizePx * 2) {
                    val sample = (minSide / (targetSizePx * 2)).coerceAtLeast(1)
                    decoder.setTargetSampleSize(sample)
                }
            }
        } else {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val minSide = minOf(boundsOpts.outWidth, boundsOpts.outHeight)
            var inSampleSize = 1
            while (minSide > 0 && (minSide / (inSampleSize * 2)) >= targetSizePx) {
                inSampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } ?: return null

        val width = decodedBitmap.width
        val height = decodedBitmap.height
        if (width <= 0 || height <= 0) return null

        val squareSize = minOf(width, height)
        val xOffset = (width - squareSize) / 2
        val yOffset = (height - squareSize) / 2
        croppedBitmap = Bitmap.createBitmap(decodedBitmap, xOffset, yOffset, squareSize, squareSize)

        val finalBitmap = if (squareSize > targetSizePx) {
            scaledBitmap = Bitmap.createScaledBitmap(croppedBitmap, targetSizePx, targetSizePx, true)
            scaledBitmap
        } else {
            croppedBitmap
        }

        val out = ByteArrayOutputStream()
        if (!finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 100), out)) {
            return null
        }
        out.toByteArray()
    } catch (_: Exception) {
        null
    } finally {
        if (scaledBitmap != null && scaledBitmap !== croppedBitmap) scaledBitmap.recycle()
        if (croppedBitmap != null && croppedBitmap !== decodedBitmap) croppedBitmap.recycle()
        decodedBitmap?.recycle()
    }
}
