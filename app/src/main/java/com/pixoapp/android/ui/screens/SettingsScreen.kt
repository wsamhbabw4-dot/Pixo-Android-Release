package com.pixoapp.android.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixoapp.android.data.backup.PixoProjectBackupManager
import com.pixoapp.android.ui.theme.PixoThemePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val appearanceAccents = listOf(
    Color(0xFF54DDF2), Color(0xFF7C83FF), Color(0xFF22C58B),
    Color(0xFFFF9F43), Color(0xFFFF6B9A), Color(0xFFE0B84F),
)

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupInProgress by remember { mutableStateOf(false) }
    val selectedMode = PixoThemePreferences.mode
    val selectedAccent = PixoThemePreferences.accentIndex

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null && !backupInProgress) {
            scope.launch {
                backupInProgress = true
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val manager = PixoProjectBackupManager(context)
                        context.contentResolver.openOutputStream(uri)?.use(manager::exportProjects)
                            ?: error("تعذر إنشاء ملف النسخة الاحتياطية.")
                    }
                }
                result.onSuccess { count ->
                    Toast.makeText(context, "تم تصدير " + count + " مشروعاً.", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    Toast.makeText(context, error.message ?: "تعذر تصدير المشاريع.", Toast.LENGTH_LONG).show()
                }
                backupInProgress = false
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && !backupInProgress) {
            scope.launch {
                backupInProgress = true
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val manager = PixoProjectBackupManager(context)
                        context.contentResolver.openInputStream(uri)?.use(manager::importProjects)
                            ?: error("تعذر فتح ملف النسخة الاحتياطية.")
                    }
                }
                result.onSuccess { importResult ->
                    Toast.makeText(
                        context,
                        "استُعيد " + importResult.imported + " مشروعاً، وتُخطّي " + importResult.skippedExisting + " مشروعاً.",
                        Toast.LENGTH_LONG,
                    ).show()
                }.onFailure { error ->
                    Toast.makeText(context, error.message ?: "تعذرت استعادة المشاريع.", Toast.LENGTH_LONG).show()
                }
                backupInProgress = false
            }
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("الإعدادات", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "خصص مساحة عملك. تُحفظ تفضيلات المظهر محلياً على هذا الجهاز.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("نسخ المشاريع واستعادتها", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "احفظ بيانات المشاريع في ملف JSON على جهازك أو استعدها منه. لا تتضمن النسخة مفاتيح API أو بيانات الدخول أو ملفات الوسائط.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = { exportLauncher.launch("Pixo-projects-backup.json") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !backupInProgress,
                ) { Text("تصدير نسخة احتياطية") }
                Button(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/json")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !backupInProgress,
                ) { Text("استعادة من نسخة احتياطية") }
                if (backupInProgress) {
                    CircularProgressIndicator()
                    Text("جارٍ تنفيذ النسخ الاحتياطي...")
                }
            }
        }
        PixoSecurityAndHealthPanel()
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("المظهر", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                listOf("dark" to "داكن", "light" to "فاتح", "system" to "حسب إعداد الجهاز").forEach { (mode, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            PixoThemePreferences.update(context, newMode = mode)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedMode == mode,
                            onClick = { PixoThemePreferences.update(context, newMode = mode) },
                        )
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("لون Pixo الرئيسي", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("اختر لوناً للأزرار والعناصر التفاعلية.", style = MaterialTheme.typography.bodySmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    appearanceAccents.forEachIndexed { index, color ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(
                                modifier = Modifier.size(38.dp)
                                    .background(color, CircleShape)
                                    .clickable { PixoThemePreferences.update(context, newAccentIndex = index) },
                            )
                            if (selectedAccent == index) {
                                Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("الخصوصية والأمان", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "مفاتيح مزوّدي الذكاء الاصطناعي تُحفظ مشفّرة محلياً. لا تشارك مفاتيح API أو كلمات المرور.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "لا تُرسل ملفاتك المحلية إلى خدمة خارجية إلا عند استخدام ميزة تتطلب تلك الخدمة.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("حول Pixo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Pixo · مساحة إبداع واستكشاف", style = MaterialTheme.typography.bodyLarge)
                Text("الإصدار 1.0.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("أدوات الإبداع في مساحة واحدة، مع حفظ مشاريعك على جهازك.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
