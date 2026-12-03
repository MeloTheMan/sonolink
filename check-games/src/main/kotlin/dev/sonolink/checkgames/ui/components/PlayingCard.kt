package dev.sonolink.checkgames.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.checkgames.ui.TablePresenter
import dev.sonolink.checkgames.ui.theme.Pumpkin

private val CardRed = Color(0xFFC62828)
private val CardBlack = Color(0xFF1B1B1B)
private val JokerPurple = Color(0xFF6A1B9A)

/** Text colour of a suit symbol on a white card. */
fun suitColor(suit: Suit?): Color = when {
    suit == null -> JokerPurple
    suit.isRed -> CardRed
    else -> CardBlack
}

/**
 * A face-up card drawn with Compose only: rank and suit symbol, red for hearts and diamonds, purple Joker.
 * [badge] shows the selection order and lifts the card.
 */
@Composable
fun PlayingCard(
    card: Card,
    modifier: Modifier = Modifier,
    width: Dp = 56.dp,
    badge: Int? = null,
    onClick: (() -> Unit)? = null,
) {
    val color = suitColor(card.suit)
    val spoken = TablePresenter.spokenName(card)
    Box(modifier) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color.White,
            border = BorderStroke(if (badge != null) 3.dp else 1.dp, if (badge != null) Pumpkin else Color(0xFF9E9E9E)),
            shadowElevation = 2.dp,
            modifier = Modifier
                .size(width, width * 1.45f)
                .offset(y = if (badge != null) (-8).dp else 0.dp)
                .let { if (onClick != null) it.clickable(onClick = onClick) else it }
                .semantics(mergeDescendants = true) {
                    contentDescription = if (badge != null) "$spoken, selected $badge" else spoken
                    if (onClick != null) selected = badge != null
                },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(4.dp).clearAndSetSemantics {},
            ) {
                if (card.isJoker) {
                    Text("\u2605", color = color, fontSize = (width.value * 0.45f).sp)
                    Text("JOKER", color = color, fontSize = (width.value * 0.17f).sp, fontWeight = FontWeight.Bold)
                } else {
                    Text(
                        Card.rankLabel(card.rank),
                        color = color,
                        fontSize = (width.value * 0.36f).sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(card.suit?.symbol ?: "", color = color, fontSize = (width.value * 0.40f).sp)
                }
            }
        }
        if (badge != null) {
            Surface(
                shape = CircleShape,
                color = Pumpkin,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-14).dp)
                    .size(22.dp)
                    .clearAndSetSemantics {},
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("$badge", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** The back of a card, used for the draw pile. */
@Composable
fun CardBack(count: Int, modifier: Modifier = Modifier, width: Dp = 56.dp) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF3E2723),
        border = BorderStroke(2.dp, Pumpkin),
        modifier = modifier.size(width, width * 1.45f),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text("$count", color = Pumpkin, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
    }
}
