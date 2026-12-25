package com.nuvio.app.foldable.hinge

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class KeepRowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a grid with other columns keeps the poster that was on top`() {
        val header = 2
        val list = LazyListState(firstVisibleItemIndex = header + 20)
        var columns by mutableIntStateOf(3)
        compose.setContent {
            KeepRowInColumns(list, columns, header)
            val rows = header + 120 / columns
            LazyColumn(Modifier.size(200.dp), list) { items(rows) { Spacer(Modifier.fillMaxWidth().height(50.dp)) } }
        }
        compose.runOnIdle { columns = 6 }
        assertEquals(header + 10, compose.runOnIdle { list.firstVisibleItemIndex })
        compose.runOnIdle { columns = 3 }
        assertEquals(header + 20, compose.runOnIdle { list.firstVisibleItemIndex })
    }
}
