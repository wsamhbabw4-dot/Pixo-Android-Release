package com.pixoapp.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixoapp.android.R

private data class HelpArticle(
    val categoryRes: Int,
    val questionRes: Int,
    val answerRes: Int,
)

private val HELP_ARTICLES = listOf(
    HelpArticle(R.string.help_offline_category, R.string.help_offline_q, R.string.help_offline_a),
    HelpArticle(R.string.help_ai_category, R.string.help_ai_q, R.string.help_ai_a),
    HelpArticle(R.string.help_ai_category, R.string.help_veo_q, R.string.help_veo_a),
    HelpArticle(R.string.help_export_category, R.string.help_export_q, R.string.help_export_a),
    HelpArticle(R.string.help_compat_category, R.string.help_compat_q, R.string.help_compat_a),
    HelpArticle(R.string.help_3d_category, R.string.help_3d_q, R.string.help_3d_a),
    HelpArticle(R.string.help_health_category, R.string.help_health_q, R.string.help_health_a),
)

@Composable
fun HelpFaqScreen() {
    val resources = LocalContext.current.resources
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<Int?>(null) }
    val categories = HELP_ARTICLES.map(HelpArticle::categoryRes).distinct()
    val filteredArticles = HELP_ARTICLES.filter { article ->
        (selectedCategory == null || article.categoryRes == selectedCategory) &&
            (query.isBlank() ||
                resources.getString(article.questionRes).contains(query, ignoreCase = true) ||
                resources.getString(article.answerRes).contains(query, ignoreCase = true))
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.help_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.help_search)) },
            singleLine = true,
        )
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                AssistChip(
                    onClick = { selectedCategory = null },
                    label = { Text(stringResource(R.string.help_all)) },
                )
            }
            items(categories) { categoryRes ->
                AssistChip(
                    onClick = {
                        selectedCategory = if (selectedCategory == categoryRes) null else categoryRes
                    },
                    label = { Text(resources.getString(categoryRes)) },
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filteredArticles) { article ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            resources.getString(article.questionRes),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(resources.getString(article.answerRes), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            resources.getString(article.categoryRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
            if (filteredArticles.isEmpty()) {
                item { Text(stringResource(R.string.help_no_results)) }
            }
        }
    }
}
