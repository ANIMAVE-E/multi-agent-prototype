package com.example

import com.example.ui.screens.CodeBlock
import com.example.ui.screens.buildPreviewHtml
import com.example.ui.screens.extractCodeBlocks
import com.example.ui.screens.jsxToHtml
import com.example.ui.screens.stripCodeBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPagePreviewTest {
    @Test fun htmlPageRendersAsDocument() {
        val html = buildPreviewHtml(CodeBlock("html", "<!DOCTYPE html><html><body><h1 style='color:red'>Hi</h1></body></html>"))
        assertTrue(html.contains("<h1"))
        val frag = buildPreviewHtml(CodeBlock("html", "<main><h1>Landing</h1><button>Go</button></main>"))
        assertTrue(frag.contains("<!DOCTYPE html>") && frag.contains("Landing"))
    }
    @Test fun reactPageConvertsToRenderableHtml() {
        val code = """
            import React from 'react';
            export default function App() {
              const name = "World";
              return (
                <div className="hero" style={{background:'#123'}}>
                  <h1>Hello {name}</h1>
                  <p>Welcome to my page</p>
                  <button onClick={() => alert(1)}>Get Started</button>
                </div>
              );
            }
        """.trimIndent()
        val html = buildPreviewHtml(CodeBlock("jsx", code))
        assertTrue(html.contains("class=\"hero\""))
        assertTrue(html.contains("<h1>Hello"))
        assertTrue(html.contains("Get Started"))
        assertTrue(!html.contains("className"))
        assertTrue(!html.contains("onClick"))
    }
    @Test fun unfencedAndUnclosedCodeBecomeCards() {
        val raw = extractCodeBlocks("Here is your page:\n<!DOCTYPE html><html><body><h1>Page</h1></body></html>")
        assertEquals(1, raw.size); assertEquals("html", raw[0].language)
        assertTrue(!stripCodeBlocks("Here is your page:\n<!DOCTYPE html><html><body><h1>Page</h1></body></html>").contains("<h1>"))
        val unclosed = extractCodeBlocks("```jsx\nexport default function App(){ return <div><h1>Hi</h1></div> }")
        assertEquals(1, unclosed.size)
        val noNewline = extractCodeBlocks("```html <div><h1>Hi</h1></div>```")
        assertEquals(1, noNewline.size)
    }
    @Test fun jsxTextExpressionsKept() {
        val html = jsxToHtml("export default function App(){ return (<section><h2>{'Our Services'}</h2></section>) }")
        assertTrue(html.contains("Our Services"))
    }
}
