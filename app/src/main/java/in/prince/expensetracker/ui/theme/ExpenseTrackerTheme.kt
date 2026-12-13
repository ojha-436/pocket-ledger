package in.prince.expensetracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Forest = Color(0xFF126B52)
private val Ink = Color(0xFF192B25)
private val Mint = Color(0xFFE2F0E9)
private val Paper = Color(0xFFF7F8F3)

@Composable
fun ExpenseTrackerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Forest,
            onPrimary = Color.White,
            secondary = Color(0xFFE1A95A),
            background = Paper,
            surface = Color.White,
            surfaceVariant = Mint,
            onBackground = Ink,
            onSurface = Ink,
        ),
        content = content,
    )
}
