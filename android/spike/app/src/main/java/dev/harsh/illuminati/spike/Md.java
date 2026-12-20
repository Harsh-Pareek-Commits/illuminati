package dev.harsh.illuminati.spike;

import android.content.Context;
import android.graphics.Typeface;
import android.text.style.ForegroundColorSpan;
import android.widget.TextView;

import org.commonmark.node.Emphasis;
import org.commonmark.node.StrongEmphasis;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.Markwon;
import io.noties.markwon.MarkwonSpansFactory;
import io.noties.markwon.core.MarkwonTheme;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.ext.tables.TableTheme;

/**
 * Full Markdown (headings, lists, tables, emphasis, quotes, code) rendered natively, in the app's look:
 * Source Serif for prose and headings, gold list markers and links, quiet tables.
 */
final class Md {
    private static Markwon markwon;
    private static String builtFor;  // the palette it was built with; a change in Settings rebuilds it

    static void render(TextView view, String markdown) {
        get(view.getContext()).setMarkdown(view, markdown == null ? "" : markdown.trim());
    }

    private static synchronized Markwon get(Context c) {
        if (markwon != null && Theme.current().equals(builtFor)) return markwon;
        Context app = c.getApplicationContext();
        builtFor = Theme.current();
        TableTheme table = TableTheme.buildWithDefaults(app)
                .tableBorderColor(Theme.LINE)
                .tableBorderWidth(Theme.dp(app, 1))
                .tableCellPadding(Theme.dp(app, 8))
                .tableHeaderRowBackgroundColor(Theme.SURFACE2)
                .tableOddRowBackgroundColor(Theme.BG)
                .tableEvenRowBackgroundColor(0)
                .build();
        markwon = Markwon.builder(app)
                .usePlugin(StrikethroughPlugin.create())
                .usePlugin(TablePlugin.create(table))
                .usePlugin(new AbstractMarkwonPlugin() {
                    @Override
                    public void configureTheme(MarkwonTheme.Builder b) {
                        b.headingTypeface(Theme.serifBold())
                                .headingTextSizeMultipliers(new float[]{1.42F, 1.22F, 1.1F, 1F, .94F, .9F})
                                .headingBreakHeight(0)
                                .blockMargin(Theme.dp(app, 18))
                                .listItemColor(Theme.GOLD)
                                .bulletWidth(Theme.dp(app, 5))
                                .linkColor(Theme.GOLD)
                                .isLinkUnderlined(false)
                                .blockQuoteColor(Theme.GOLD_LINE)
                                .blockQuoteWidth(Theme.dp(app, 3))
                                .codeTypeface(Typeface.MONOSPACE)
                                .codeBlockTypeface(Typeface.MONOSPACE)
                                .codeTextColor(Theme.GOLD)
                                .codeBackgroundColor(Theme.RAISED)
                                .codeBlockTextColor(Theme.SOFT)
                                .codeBlockBackgroundColor(Theme.SURFACE2)
                                .codeBlockMargin(Theme.dp(app, 12))
                                .thematicBreakColor(Theme.HAIR)
                                .thematicBreakHeight(Theme.dp(app, 1));
                    }

                    @Override
                    public void configureSpansFactory(MarkwonSpansFactory.Builder b) {
                        // Real serif bold/italic faces instead of synthesized ones.
                        b.setFactory(StrongEmphasis.class, (cfg, props) -> new Object[]{
                                new Theme.FontSpan(Theme.serifBold()), new ForegroundColorSpan(Theme.TEXT)});
                        b.setFactory(Emphasis.class, (cfg, props) -> new Theme.FontSpan(Theme.serifItalic()));
                    }
                })
                .build();
        return markwon;
    }
}
