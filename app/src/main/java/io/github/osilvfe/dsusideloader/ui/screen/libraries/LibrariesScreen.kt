package io.github.osilvfe.dsusideloader.ui.screen.libraries

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.util.withJson
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.ui.components.ApplicationScreen
import io.github.osilvfe.dsusideloader.ui.components.TopBar
import io.github.osilvfe.dsusideloader.ui.screen.Destinations

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrariesScreen(
    navigate: (String) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    // Reference the generated resource by id: name-based lookup would let the
    // resource shrinker strip aboutlibraries.json from release builds.
    val libraries = remember(context) {
        Libs
            .Builder()
            .withJson(context, R.raw.aboutlibraries)
            .build()
            .libraries
    }

    val appBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(appBarState)

    ApplicationScreen(
        enableDefaultScrollBehavior = false,
        columnContent = false,
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .padding(start = 10.dp, end = 10.dp),
        topBar = {
            TopBar(
                barTitle = stringResource(id = R.string.libraries_title),
                scrollBehavior = scrollBehavior,
                onClickBackButton = { navigate(Destinations.Up) },
            )
        },
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(libraries.size) { index ->
                val thisLibrary = libraries[index]
                val licenses = thisLibrary.licenses.joinToString { it.name }
                val urlToOpen = thisLibrary.website ?: ""
                ListItem(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (urlToOpen.isNotEmpty()) {
                            uriHandler.openUri(urlToOpen)
                        }
                    },
                    content = { Text(text = thisLibrary.name) },
                    supportingContent = if (licenses.isNotEmpty()) {
                        { Text(text = licenses) }
                    } else {
                        null
                    },
                    shapes = ListItemDefaults.segmentedShapes(
                        index = index,
                        count = libraries.size,
                    ),
                    colors = ListItemDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
            }
            item { Spacer(modifier = Modifier.padding(26.dp)) }
        }
    }
}
