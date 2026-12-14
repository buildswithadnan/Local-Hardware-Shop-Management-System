package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.ReportsExportGenerator
import com.thsms.shared.business.ThsmsReportsCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.ReportPeriod
import com.thsms.shared.domain.model.ReportSection
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.components.StatusBanner
import com.thsms.shared.ui.platform.CatalogPlatformActions
import kotlinx.coroutines.launch

@Composable
fun ReportsScreen(
  authState: SessionState.Authenticated,
  reportsCoordinator: ThsmsReportsCoordinator,
  syncCoordinator: ThsmsSyncCoordinator,
  platformActions: CatalogPlatformActions,
  modifier: Modifier = Modifier,
) {
  val reportsState by reportsCoordinator.state.collectAsState()
  val syncState by syncCoordinator.state.collectAsState()
  val coroutineScope = rememberCoroutineScope()

  Column(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    StatusBanner(
      error = reportsState.bannerError ?: syncState.bannerError,
      info = reportsState.bannerInfo ?: syncState.bannerInfo,
      onDismiss = {
        reportsCoordinator.clearBanners()
        syncCoordinator.clearBanners()
      },
    )

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ReportPeriod.entries.forEach { period ->
        FilterChip(
          selected = reportsState.selectedPeriod == period,
          onClick = { reportsCoordinator.selectPeriod(period) },
          label = { Text(period.label) },
          modifier = Modifier.testTag("report_period_${period.name.lowercase()}"),
        )
      }
    }

    if (reportsState.branches.isNotEmpty()) {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = reportsState.selectedBranchId == null,
          onClick = { reportsCoordinator.selectBranch(null) },
          label = { Text("All Branches") },
          modifier = Modifier.testTag("report_branch_all"),
        )
        reportsState.branches.forEach { branch ->
          FilterChip(
            selected = reportsState.selectedBranchId == branch.id,
            onClick = { reportsCoordinator.selectBranch(branch.id) },
            label = { Text(branch.name) },
            modifier = Modifier.testTag("report_branch_${branch.code}"),
          )
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ReportSection.entries.forEach { section ->
        val label = if (section == ReportSection.SYNC_QUEUE && syncState.totalQueuedCount > 0) {
          "${section.label} (${syncState.totalQueuedCount})"
        } else {
          section.label
        }
        FilterChip(
          selected = reportsState.selectedSection == section,
          onClick = { reportsCoordinator.selectSection(section) },
          label = { Text(label) },
          modifier = Modifier.testTag("report_tab_${section.name.lowercase()}"),
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = { syncCoordinator.triggerSyncInBackground(authState.session, authState.activeStore, ignoreBackoff = true) },
        enabled = !syncState.isSyncing,
        modifier = Modifier.height(48.dp).testTag("reports_quick_sync_button"),
      ) {
        Icon(Icons.Filled.Sync, contentDescription = "Sync store data", modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Refresh", fontWeight = FontWeight.Medium)
      }

      if (authState.capabilities.canExportReports && reportsState.selectedSection != ReportSection.SYNC_QUEUE) {
        OutlinedButton(
          onClick = {
            val csv = ReportsExportGenerator.generateCsv(reportsState.dashboard, reportsState.selectedSection)
            val fileName = ReportsExportGenerator.suggestedCsvFileName(authState.activeStore.code, reportsState.selectedSection)
            coroutineScope.launch {
              when (val res = platformActions.exportCsvFile(fileName, csv)) {
                is AppResult.Success -> {
                  val path = res.value
                  reportsCoordinator.setInfoBanner(
                    if (path != null) "CSV exported: $fileName" else "CSV export cancelled."
                  )
                }
                is AppResult.Failure -> reportsCoordinator.setErrorBanner(res.error.message)
              }
            }
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("reports_export_csv_button"),
        ) {
          Icon(Icons.Filled.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("CSV")
        }

        OutlinedButton(
          onClick = {
            val pdfBytes = ReportsExportGenerator.generateReportPdfBytes(reportsState.dashboard, reportsState.selectedSection)
            val fileName = ReportsExportGenerator.suggestedPdfFileName(authState.activeStore.code, reportsState.selectedSection)
            val title = "${authState.activeStore.name} ${reportsState.selectedSection.label} Report"
            coroutineScope.launch {
              when (val res = platformActions.exportReportPdf(fileName, title, pdfBytes)) {
                is AppResult.Success -> {
                  val path = res.value
                  reportsCoordinator.setInfoBanner(
                    if (path != null) "PDF exported: $fileName" else "PDF export cancelled."
                  )
                }
                is AppResult.Failure -> reportsCoordinator.setErrorBanner(res.error.message)
              }
            }
          },
          modifier = Modifier.weight(1f).height(48.dp).testTag("reports_export_pdf_button"),
        ) {
          Icon(Icons.Filled.PictureAsPdf, contentDescription = "Export PDF", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("PDF")
        }
      }
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when (reportsState.selectedSection) {
        ReportSection.OVERVIEW -> ReportsOverviewSection(reportsState.dashboard)
        ReportSection.VALUATION -> ReportsValuationSection(reportsState.dashboard)
        ReportSection.LOW_STOCK -> ReportsLowStockSection(reportsState.dashboard)
        ReportSection.AR_AP -> ReportsArApSection(reportsState.dashboard)
        ReportSection.PRODUCTS -> ReportsProductsSection(reportsState.dashboard)
        ReportSection.DAILY_CLOSE -> ReportsDailyClosingSection(reportsState.dashboard)
        ReportSection.SYNC_QUEUE -> SyncStatusSection(
          syncState = syncState,
          canResolveConflicts = authState.capabilities.canResolveSyncConflicts,
          onSyncNow = { syncCoordinator.triggerSyncInBackground(authState.session, authState.activeStore, ignoreBackoff = true) },
          onRetryOperation = { opId -> syncCoordinator.retryOperation(authState.session, authState.activeStore, opId) },
          onAdjustAndRetryOperation = { opId -> syncCoordinator.adjustConflictToAvailableStockAndRetry(authState.session, authState.activeStore, opId) },
          onDiscardOperation = { opId -> syncCoordinator.discardOperation(authState.session, authState.activeStore, opId) },
        )
      }
    }
  }
}
