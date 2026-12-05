package com.example.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ChatMessage
import com.example.data.ImageAttachmentHelper
import com.example.ui.components.formatMessageTime

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MessageBubbleItem(
    message: ChatMessage,
    currentUserId: String,
    isGroup: Boolean,
    isReadByOther: Boolean,
    showReadReceipt: Boolean,
    isSameSenderAsPrev: Boolean,
    isSameSenderAsNext: Boolean,
    onLongPress: () -> Unit,
    onToggleReaction: (String) -> Unit,
    onVotePoll: (Int) -> Unit,
    onImageClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isMine = message.senderId == currentUserId

    if (message.messageType == "system") {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
        return
    }

    val bubbleShape = RoundedCornerShape(
        topStart = if (!isMine && isSameSenderAsPrev) 6.dp else 18.dp,
        topEnd = if (isMine && isSameSenderAsPrev) 6.dp else 18.dp,
        bottomStart = if (!isMine && isSameSenderAsNext) 6.dp else if (!isMine) 5.dp else 18.dp,
        bottomEnd = if (isMine && isSameSenderAsNext) 6.dp else if (isMine) 5.dp else 18.dp,
    )

    val bubbleColor = when {
        message.deleted -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        isMine -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        message.deleted -> MaterialTheme.colorScheme.onSurfaceVariant
        isMine -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val metaColor = when {
        message.deleted -> MaterialTheme.colorScheme.onSurfaceVariant
        isMine -> MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (isMine) 56.dp else 14.dp,
                end = if (isMine) 14.dp else 56.dp,
                top = if (isSameSenderAsPrev) 2.dp else 8.dp,
                bottom = 2.dp,
            ),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
    ) {
        if (!isMine && isGroup && !isSameSenderAsPrev) {
            Text(
                text = message.senderName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 10.dp, bottom = 3.dp),
            )
        }

        Surface(
            shape = bubbleShape,
            color = bubbleColor,
            tonalElevation = if (isMine) 0.dp else 1.dp,
            modifier = Modifier
                .widthIn(min = 72.dp, max = 320.dp)
                .clip(bubbleShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress,
                ),
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 13.dp, vertical = 9.dp)
                    .animateContentSize(),
            ) {
                // Quoted Reply Context
                if (!message.deleted && !message.replyToPreview.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isMine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 7.dp),
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(28.dp)
                                    .background(
                                        if (isMine) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.primary,
                                        RoundedCornerShape(2.dp),
                                    )
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = message.replyToSender ?: "Reply",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isMine) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                )
                                Text(
                                    text = message.replyToPreview.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = metaColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Deleted Tombstone
                if (message.deleted) {
                    Text(
                        text = stringResource(R.string.deleted_message_placeholder),
                        style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                        color = textColor,
                    )
                } else {
                    // Photo Attachment
                    if (!message.imageData.isNullOrBlank()) {
                        val bitmap = remember(message.imageData) {
                            ImageAttachmentHelper.decodeDataUriToBitmap(message.imageData)
                        }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "Shared photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onImageClick(message.imageData) },
                            )
                            if (message.text.isNotBlank()) {
                                Spacer(Modifier.height(7.dp))
                            }
                        }
                    }

                    // Live Interactive Poll
                    if (message.messageType == "poll" && !message.pollOptions.isNullOrEmpty()) {
                        PollBubbleContent(
                            question = message.pollQuestion ?: message.text,
                            options = message.pollOptions,
                            votes = message.pollVotes,
                            currentUserId = currentUserId,
                            isMine = isMine,
                            onVote = onVotePoll,
                        )
                    } else if (message.text.isNotBlank()) {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor,
                        )
                    }
                }

                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (message.edited && !message.deleted) {
                        Text(
                            text = stringResource(R.string.edited_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = metaColor,
                        )
                    }
                    Text(
                        text = formatMessageTime(message.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = metaColor,
                    )
                    if (isMine && !message.deleted) {
                        Icon(
                            imageVector = Icons.Rounded.DoneAll,
                            contentDescription = if (isReadByOther && showReadReceipt) "Read" else "Sent",
                            tint = if (isReadByOther && showReadReceipt) MaterialTheme.colorScheme.onPrimary
                            else metaColor,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }

        // Reaction Pills
        val nonEmptyReactions = message.reactions.filter { it.value.isNotEmpty() }
        if (nonEmptyReactions.isNotEmpty() && !message.deleted) {
            FlowRow(
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                nonEmptyReactions.forEach { (emoji, users) ->
                    val reactedByMe = currentUserId in users
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (reactedByMe) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .border(
                                width = 0.7.dp,
                                color = if (reactedByMe) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleReaction(emoji) },
                    ) {
                        Text(
                            text = "$emoji ${users.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (reactedByMe) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PollBubbleContent(
    question: String,
    options: List<String>,
    votes: Map<String, List<String>>,
    currentUserId: String,
    isMine: Boolean,
    onVote: (Int) -> Unit,
) {
    val totalVotes = votes.values.sumOf { it.size }
    val titleColor = if (isMine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val subColor = if (isMine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f)
    else MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier.widthIn(min = 210.dp, max = 280.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Poll,
                contentDescription = null,
                tint = titleColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "POLL",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = subColor,
            )
        }
        Text(
            text = question,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = titleColor,
        )
        Spacer(Modifier.height(2.dp))
        options.forEachIndexed { index, option ->
            val voters = votes[index.toString()] ?: emptyList()
            val votedByMe = currentUserId in voters
            val fraction = if (totalVotes == 0) 0f else voters.size.toFloat() / totalVotes.toFloat()
            val percent = (fraction * 100).toInt()

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isMine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onVote(index) },
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (totalVotes > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction.coerceIn(0.04f, 1f))
                                .matchParentSize()
                                .background(
                                    if (isMine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.18f)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                )
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (votedByMe) Icons.Rounded.CheckCircle
                            else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = titleColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = option,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (votedByMe) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = titleColor,
                            modifier = Modifier.weight(1f),
                        )
                        if (totalVotes > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "$percent%",
                                style = MaterialTheme.typography.labelSmall,
                                color = subColor,
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = if (totalVotes == 1) "1 vote" else "$totalVotes votes",
            style = MaterialTheme.typography.labelSmall,
            color = subColor,
        )
    }
}
