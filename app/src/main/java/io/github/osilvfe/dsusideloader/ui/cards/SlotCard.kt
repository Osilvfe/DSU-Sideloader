package io.github.osilvfe.dsusideloader.ui.cards

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.osilvfe.dsusideloader.R
import io.github.osilvfe.dsusideloader.model.DsuSlots
import io.github.osilvfe.dsusideloader.ui.components.CardBox
import io.github.osilvfe.dsusideloader.ui.components.buttons.ActionButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.ActionButtonRole
import io.github.osilvfe.dsusideloader.ui.components.buttons.PrimaryButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.SecondaryButton
import io.github.osilvfe.dsusideloader.ui.screen.home.SlotCardState

/**
 * Picks the slot the next installation targets and says which one boots next. What is installed in
 * that slot, and what can be done with it (update, reboot, remove), is reported and offered by the
 * installation card.
 *
 * Only shown for a root-backed service that uses the builtin installer on a device implementing
 * DSU slots: gsid refuses to list the installations of a shell, and the system installer removes
 * the active slot before every installation, so neither the state nor a second slot could be
 * trusted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SlotCard(
    uiState: SlotCardState,
    isInstalling: Boolean,
    onSelectSlot: (String) -> Unit,
    onActivateSlot: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isCreatingSlot by rememberSaveable { mutableStateOf(false) }
    var newSlotName by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val candidate = newSlotName.trim()
    val isCandidateValid = DsuSlots.isValid(candidate)
    val canCreateSlot = isCandidateValid && candidate !in uiState.slots
    val isSelectedInstalled = uiState.selectedSlot in uiState.installedSlots
    val canActivate = isSelectedInstalled && uiState.selectedSlot != uiState.activeSlot

    LaunchedEffect(isCreatingSlot) {
        if (isCreatingSlot) {
            focusRequester.requestFocus()
        }
    }

    CardBox(
        modifier = modifier,
        cardTitle = stringResource(id = R.string.dsu_slot),
    ) {
        Text(
            modifier = Modifier.padding(bottom = 4.dp),
            text = if (uiState.activeSlot.isEmpty()) {
                stringResource(id = R.string.dsu_slot_none)
            } else {
                stringResource(id = R.string.dsu_slot_active, uiState.activeSlot)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (uiState.installedSlots.isNotEmpty()) {
            Text(
                modifier = Modifier.padding(bottom = 4.dp),
                text = stringResource(
                    id = R.string.dsu_slot_installed,
                    uiState.installedSlots.joinToString(", "),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(id = R.string.dsu_slot_target, uiState.selectedSlot),
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            uiState.slots.forEach { slot ->
                FilterChip(
                    selected = slot == uiState.selectedSlot,
                    onClick = { onSelectSlot(slot) },
                    label = { Text(slot) },
                    enabled = !isInstalling,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        if (!isCreatingSlot) {
            FlowRow(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canActivate) {
                    PrimaryButton(
                        text = stringResource(id = R.string.dsu_slot_activate),
                        isEnabled = !isInstalling,
                        onClick = onActivateSlot,
                    )
                }
                SecondaryButton(
                    text = stringResource(id = R.string.dsu_slot_new_action),
                    isEnabled = !isInstalling,
                    onClick = { isCreatingSlot = true },
                )
            }
        }
        AnimatedVisibility(
            visible = isCreatingSlot,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    modifier = Modifier
                        .weight(1F)
                        .focusRequester(focusRequester),
                    value = newSlotName,
                    onValueChange = { newSlotName = it },
                    label = { Text(stringResource(id = R.string.dsu_slot_new)) },
                    singleLine = true,
                    isError = newSlotName.isNotEmpty() && !isCandidateValid,
                    enabled = !isInstalling,
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canCreateSlot) {
                                onSelectSlot(candidate)
                                newSlotName = ""
                                isCreatingSlot = false
                            }
                        },
                    ),
                )
                SecondaryButton(
                    text = stringResource(id = R.string.dsu_slot_create),
                    isEnabled = canCreateSlot && !isInstalling,
                    onClick = {
                        onSelectSlot(candidate)
                        newSlotName = ""
                        isCreatingSlot = false
                    },
                )
                ActionButton(
                    text = stringResource(id = R.string.cancel),
                    role = ActionButtonRole.Text,
                    onClick = {
                        newSlotName = ""
                        isCreatingSlot = false
                    },
                )
            }
        }
    }
}
