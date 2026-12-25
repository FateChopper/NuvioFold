package com.nuvio.app.features.themestore

import androidx.compose.runtime.Composable
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle

/** The hosting view controller owns the status bar's style. */
@Composable
internal actual fun SystemBarIcons(dark: Boolean) = Unit

internal actual fun skinClockText(): String =
    NSDateFormatter.localizedStringFromDate(NSDate(), NSDateFormatterNoStyle, NSDateFormatterShortStyle)
