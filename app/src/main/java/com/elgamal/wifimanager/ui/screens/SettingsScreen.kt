@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.elgamal.wifimanager.app.Updater
import com.elgamal.wifimanager.data.AppSettings
import com.elgamal.wifimanager.data.SecretBox
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import com.elgamal.wifimanager.work.Notifier
import com.elgamal.wifimanager.work.Scheduler
import kotlinx.coroutines.launch

@Composable
private fun SwitchRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, so tapping the words works too (not only the small switch).
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
        .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
        .padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, null)
    }
}

@Composable
private fun <T> ChipRow(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, label) -> FilterChip(v == selected, { onPick(v) }, { Text(label) }) }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, go: (String) -> Unit) {
    val s by vm.store.settings.collectAsState()
    val ctx = vm.wa
    val scope = rememberCoroutineScope()
    fun update(f: (AppSettings) -> AppSettings) {
        vm.store.updateSettings(f)
        Scheduler.apply(ctx, vm.store.settings.value)
    }

    SubScreen(t("الإعدادات", "Settings"), null) {
        SectionTitle(t("الشكل واللغة", "Look and language"))
        AppCard {
            Text(t("اللغة", "Language"), fontWeight = FontWeight.Medium)
            ChipRow(listOf("ar" to "العربية", "en" to "English"), s.language.ifBlank { "ar" }) { v -> update { it.copy(language = v) } }
            Spacer(Modifier.height(8.dp))
            Text(t("المظهر", "Theme"), fontWeight = FontWeight.Medium)
            ChipRow(listOf("dark" to t("داكن", "Dark"), "light" to t("فاتح", "Light"), "system" to t("زي الموبايل", "Follow phone")), s.theme) { v -> update { it.copy(theme = v) } }
        }

        SectionTitle(t("التنبيهات", "Alerts"))
        AppCard {
            SwitchRow(t("جهاز جديد دخل الشبكة", "New device joined"), null, s.newDeviceAlerts) { v -> update { it.copy(newDeviceAlerts = v) } }
            SwitchRow(t("النت وقع / رجع", "Internet down / back"), null, s.internetDownAlerts) { v -> update { it.copy(internetDownAlerts = v) } }
            Text(t("بيفحص كل", "Checks every"), style = MaterialTheme.typography.labelMedium)
            ChipRow(listOf(15 to t("١٥ دقيقة", "15 min"), 30 to t("٣٠ دقيقة", "30 min"), 60 to t("ساعة", "1 hour")), s.monitorEveryMinutes) { v -> update { it.copy(monitorEveryMinutes = v) } }
            Text(t("أندرويد مش بيسمح بفحص في الخلفية أقل من كل ١٥ دقيقة، وممكن يأخره شوية لو البطارية في وضع التوفير.", "Android doesn't allow background checks more often than every 15 minutes, and may delay them in battery saver."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionTitle(t("تنبيه على تليجرام (اختياري)", "Telegram alerts (optional)"))
        TelegramCard(vm, s) { f -> update(f) }

        SectionTitle(t("اختبار السرعة التلقائي", "Automatic speed test"))
        AppCard {
            SwitchRow(t("اختبر السرعة لوحده وسجّلها", "Test speed automatically and log it"), t("على الواي فاي بس، عشان ما ياكلش باقة الموبايل", "On Wi-Fi only, so it doesn't use mobile data"), s.scheduledSpeedTests) { v -> update { it.copy(scheduledSpeedTests = v) } }
            if (s.scheduledSpeedTests) ChipRow(listOf(1 to t("كل ساعة", "Hourly"), 3 to t("كل ٣ ساعات", "Every 3 h"), 6 to t("كل ٦ ساعات", "Every 6 h"), 24 to t("مرة في اليوم", "Daily")), s.speedTestEveryHours) { v -> update { it.copy(speedTestEveryHours = v) } }
        }

        SectionTitle(t("الراوتر", "Router"))
        AppCard {
            SwitchRow(t("تغيير الإعدادات مباشرة من التطبيق (تجريبي)", "Change settings directly from the app (experimental)"),
                t("مقفول: التطبيق بيفتح صفحة الراوتر ويملا الخانات وأنت تضغط «تطبيق». مفتوح: التطبيق يغيّر بنفسه، وده لازم عشان شبكة الضيوف تتقفل لوحدها والإيقاف المجدول يشتغل في الخلفية. ممكن ما يشتغلش مع كل نسخ برنامج الراوتر.",
                    "Off: the app opens the router page, fills the fields and you press Apply. On: the app changes them itself, which guest expiry and scheduled pauses need in the background. May not work on every router firmware."),
                s.experimentalWrites) { v -> update { it.copy(experimentalWrites = v) }; vm.wa.routers.reset(); vm.routerLoggedOut() }
        }

        SectionTitle(t("أسماء الشركات المصنعة", "Device makers list"))
        OuiCard(vm)

        SectionTitle(t("باقة الموبايل", "Mobile data bundle"))
        AppCard { SecondaryButton(t("استهلاك الباقة", "Data usage"), Modifier.fillMaxWidth()) { go("data") } }

        SectionTitle(t("عن التطبيق", "About"))
        AppCard {
            Text(t("راوتري", "My Router") + " " + Updater.currentVersion(vm.wa), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(t("حدود أندرويد اللي لازم تعرفها:", "Android limits worth knowing:"), fontWeight = FontWeight.Medium)
            listOf(
                t("كلمة سر الواي فاي ما تتقريش من الموبايل نفسه. التطبيق بيجيبها من الراوتر بعد ما تسجّل دخول.", "The Wi-Fi password can't be read from the phone itself; the app gets it from the router after you sign in."),
                t("من أندرويد ١٠ عناوين MAC للأجهزة مخفية، فالقايمة الكاملة بأسمائها بتيجي من الراوتر.", "Since Android 10, device MAC addresses are hidden, so the full named list comes from the router."),
                t("لازم الموقع (Location) يكون شغال عشان أندرويد يدّي اسم الشبكة والشبكات القريبة.", "Location must be on for Android to give the network name and nearby networks."),
                t("الحظر والإيقاف وشبكة الضيوف والأولوية بتعتمد على برنامج الراوتر. لو مش متاحة هتلاقي «مش مدعوم» أو هتتعمل من صفحة الراوتر.", "Blocking, pausing, guest network and priority depend on the router firmware. Where it doesn't offer them you'll see \"not supported\" or do them on the router page."),
                t("كلمات السر بتتحفظ مشفّرة على الموبايل بس ومش بتتبعت لأي حد. ملف التشخيص مافيهوش كلمات سر ولا كوكيز.", "Passwords are stored encrypted on this phone only and never sent anywhere. The diagnostic file has no passwords or cookies.")
            ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun TelegramCard(vm: MainViewModel, s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(SecretBox.decrypt(s.telegramTokenEnc) ?: "") }
    var chat by remember { mutableStateOf(s.telegramChatId ?: "") }
    var result by remember { mutableStateOf<Boolean?>(null) }
    AppCard {
        SwitchRow(t("ابعت التنبيهات على تليجرام كمان", "Also send alerts to Telegram"), null, s.telegramEnabled) { v -> update { it.copy(telegramEnabled = v) } }
        if (s.telegramEnabled) {
            Text(t("اعمل بوت من @BotFather وخد الـ token، وابعت للبوت أي رسالة، وبعدين هات رقم المحادثة (chat id) من @userinfobot.",
                "Create a bot with @BotFather and copy its token, send the bot any message, then get your chat id from @userinfobot."),
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(token, { token = it.trim() }, label = { Text("Bot token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(chat, { chat = it.trim() }, label = { Text("Chat id") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(t("حفظ", "Save"), enabled = token.isNotBlank() && chat.isNotBlank()) {
                    update { it.copy(telegramTokenEnc = SecretBox.encrypt(token), telegramChatId = chat) }
                }
                SecondaryButton(t("رسالة تجربة", "Send test"), enabled = token.isNotBlank() && chat.isNotBlank()) {
                    scope.launch { result = Notifier.sendTelegram(token, chat, "راوتري: رسالة تجربة ✅ / My Router: test message") }
                }
            }
            result?.let { Text(if (it) t("وصلت.", "Delivered.") else t("ما وصلتش. راجع الـ token ورقم المحادثة.", "Not delivered. Check the token and chat id."), color = if (it) Good else Danger) }
        }
    }
}

@Composable
private fun OuiCard(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val okText = t("تم تحميل %d شركة.", "Downloaded %d makers.")
    val failText = t("التحميل ما نجحش. جرّب تاني على شبكة تانية.", "Download failed. Try again on another network.")
    AppCard {
        Text(t("حمّل قايمة الشركات المصنعة (حوالي ٣ ميجا) عشان التطبيق يعرف نوع كل جهاز من عنوانه، زي Samsung أو Xiaomi.", "Download the makers list (about 3 MB) so the app can tell each device's brand, like Samsung or Xiaomi."),
            style = MaterialTheme.typography.bodySmall)
        SecondaryButton(if (busy) "..." else t("حمّل القايمة", "Download list"), enabled = !busy) {
            busy = true
            scope.launch {
                val r = vm.wa.oui.download()
                busy = false
                status = r.fold({ okText.format(it) }, { failText })
            }
        }
        status?.let { Text(it, color = if (it == failText) Warn else Good) }
    }
}

/** The «تحديث» tab: opens, looks for the newest version by itself, and one button updates to it. */
@Composable
fun UpdateScreen(vm: MainViewModel) {
    com.elgamal.wifimanager.ui.SubScreen(t("تحديث التطبيق", "App update"), null) {
        UpdateCard(vm)
    }
}

@Composable
private fun UpdateCard(vm: MainViewModel) {
    val ctx = vm.wa
    val scope = rememberCoroutineScope()
    var hasToken by remember { mutableStateOf(Updater.hasToken(ctx)) }
    var token by remember { mutableStateOf("") }
    var check by remember { mutableStateOf<Updater.Check?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var file by remember { mutableStateOf<java.io.File?>(null) }

    val tNoAccess = t("المفتاح مش شايف مشروع router-app. اعمل مفتاح جديد واختار المشروع ده في Repository access.", "The token can't see the router-app repo. Make a new one and pick that repo under Repository access.")
    val tBad = t("المفتاح غلط أو صلاحيته خلصت. اعمل واحد جديد وحطه هنا.", "The token is wrong or expired. Make a new one and paste it here.")
    val tNet = t("مقدرتش أوصل لجيت هاب دلوقتي. جرّب تاني بعد شوية.", "Couldn't reach GitHub right now. Try again shortly.")
    val tOther = t("الملف اللي نزل متوقّع بمفتاح تاني، فمش هيتسطب فوق نسختك.", "The downloaded file is signed with another key, so it won't install over your version.")
    val tOld = t("النسخة اللي نزلت مش أحدث من اللي عندك.", "The downloaded version isn't newer than yours.")
    val tUnread = t("الملف اللي نزل باظ. جرّب تحمّله تاني.", "The download is damaged. Try again.")
    val tLatest = t("عندك آخر نسخة.", "You have the latest version.")
    val tPerm = t("اسمح لراوتري إنه يسطّب تطبيقات من الشاشة اللي فتحت، وبعدين ارجع واضغط «سطّب» تاني.", "Allow My Router to install apps on the screen that opened, then come back and press Install again.")

    // With a token saved, look for a new version as soon as the section opens.
    androidx.compose.runtime.LaunchedEffect(hasToken) {
        if (hasToken && check == null) {
            busy = true
            val c = Updater.check(ctx); check = c; busy = false
            when (c) {
                is Updater.Check.UpToDate -> msg = true to tLatest
                Updater.Check.BadToken -> msg = false to tBad
                Updater.Check.NoAccess -> msg = false to tNoAccess
                else -> {}
            }
        }
    }

    fun startInstall(f: java.io.File) {
        if (!Updater.canInstall(ctx)) { msg = false to tPerm; Updater.openInstallPermission(ctx); return }
        Updater.install(ctx, f)
    }

    AppCard {
        Text(t("نسختك دلوقتي: ", "Your version: ") + Updater.currentVersion(ctx), fontWeight = FontWeight.Medium)
        if (!hasToken) {
            Text(t("عشان التطبيق يجيب التحديث من جيت هاب لوحده، محتاج مفتاح قراءة بس (token) لمشروع router-app، لأن المشروع خاص. اعمله مرة واحدة من جيت هاب وحطه هنا، وبيتحفظ مشفّر على الموبايل ده بس.",
                "To fetch updates from GitHub by itself, the app needs a read-only token for the router-app repo, because the repo is private. Make it once on GitHub and paste it here. It's stored encrypted on this phone only."),
                style = MaterialTheme.typography.bodySmall)
            Text(t("في جيت هاب: Settings ← Developer settings ← Fine-grained tokens ← Generate new token. في Repository access اختار router-app بس، وفي Permissions خلي Contents على Read-only.",
                "On GitHub: Settings → Developer settings → Fine-grained tokens → Generate new token. Under Repository access pick only router-app, and under Permissions set Contents to Read-only."),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            OutlinedTextField(token, { token = it.trim() }, label = { Text("GitHub token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            SecondaryButton(t("حفظ المفتاح", "Save token"), enabled = token.length >= 20) {
                Updater.saveToken(ctx, token); token = ""; hasToken = true; check = null; msg = null
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(if (busy && progress == null) "..." else t("دوّر على تحديث", "Check for update"), enabled = !busy) {
                    busy = true; msg = null; file = null
                    scope.launch {
                        val c = Updater.check(ctx); check = c; busy = false
                        when (c) {
                            is Updater.Check.UpToDate -> msg = true to tLatest
                            Updater.Check.BadToken -> msg = false to tBad
                            Updater.Check.NoAccess -> msg = false to tNoAccess
                            is Updater.Check.Failed -> msg = false to tNet
                            else -> {}
                        }
                    }
                }
                SecondaryButton(t("امسح المفتاح", "Remove token"), enabled = !busy) {
                    Updater.clearToken(ctx); hasToken = false; check = null; msg = null; file = null
                }
            }
            val c = check
            if (c is Updater.Check.Available) {
                Text(t("فيه نسخة جديدة: ", "New version: ") + c.release.version + (if (c.release.size > 0) "  (${c.release.size / 1_000_000} MB)" else ""),
                    fontWeight = FontWeight.Bold, color = Good, modifier = Modifier.padding(top = 6.dp))
                c.release.notes.takeIf { it.isNotBlank() }?.let { Text(it.take(400), style = MaterialTheme.typography.bodySmall) }
                val f = file
                if (f == null) {
                    PrimaryButton(progress?.let { t("بيحمّل ", "Downloading ") + "${(it * 100).toInt()}%" } ?: t("حدّث لآخر نسخة", "Update to the latest version"), Modifier.fillMaxWidth(), enabled = !busy) {
                        busy = true; msg = null; progress = 0f
                        scope.launch {
                            try {
                                val got = Updater.download(ctx, c.release) { p -> progress = p }
                                when (Updater.verify(ctx, got)) {
                                    Updater.Verify.OK -> { file = got; startInstall(got) }
                                    Updater.Verify.OTHER_KEY -> msg = false to tOther
                                    Updater.Verify.NOT_NEWER -> msg = false to tOld
                                    else -> msg = false to tUnread
                                }
                            } catch (e: Exception) {
                                msg = false to tNet
                            }
                            busy = false; progress = null
                        }
                    }
                } else {
                    SecondaryButton(t("سطّب", "Install")) { startInstall(f) }
                }
            }
        }
        msg?.let { (ok, text) -> Text(text, color = if (ok) Good else Warn, modifier = Modifier.padding(top = 4.dp)) }
    }
}
