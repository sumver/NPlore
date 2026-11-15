package com.twig.app.share

/**
 * Inline SVG symbols for the browser page.
 *
 * Kept as `<symbol>`s and referenced with `<use>`: the same icon appears dozens of times
 * in the grid, and one copy of each path is far smaller than inlining it per row. The
 * page's CSS and script live in `assets/share/` (see [WebUi]).
 */
internal object WebPage {

    val SPRITE = """
        <svg xmlns="http://www.w3.org/2000/svg" style="display:none">
          <symbol id="i-device" viewBox="0 0 24 24">
            <path d="M12 21 8.5 16.5h7L12 21zM1.4 8.6C4.3 5.8 8 4.2 12 4.2s7.7 1.6 10.6 4.4l-1.8 1.8C18.4 8.1
              15.3 6.8 12 6.8S5.6 8.1 3.2 10.4L1.4 8.6zM5 12.2c1.9-1.8 4.4-2.9 7-2.9s5.1 1.1 7 2.9l-1.8 1.8c-1.4
              -1.3-3.2-2.1-5.2-2.1s-3.8.8-5.2 2.1L5 12.2z"/>
          </symbol>
          <symbol id="i-menu" viewBox="0 0 24 24">
            <path d="M3 6h18v2H3zm0 5h18v2H3zm0 5h18v2H3z"/>
          </symbol>
          <symbol id="i-folder" viewBox="0 0 24 24">
            <path d="M10 4H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-8l-2-2z"/>
          </symbol>
          <symbol id="i-file" viewBox="0 0 24 24">
            <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8l-6-6zm-1 7V3.5L18.5 9H13z"/>
          </symbol>
          <symbol id="i-image" viewBox="0 0 24 24">
            <path d="M19 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V5a2 2 0 0 0-2-2zm0 16H5l3.5-4.5
              2.5 3L14.5 12l4.5 7z"/>
          </symbol>
          <symbol id="i-video" viewBox="0 0 24 24">
            <path d="M17 10.5V7a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-3.5l4 4v-11l-4 4z"/>
          </symbol>
          <symbol id="i-audio" viewBox="0 0 24 24">
            <path d="M12 3v10.6A4 4 0 1 0 14 17V7h4V3h-6z"/>
          </symbol>
          <symbol id="i-archive" viewBox="0 0 24 24">
            <path d="M20 4H4a1 1 0 0 0-1 1v3a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1V5a1 1 0 0 0-1-1zM5 11v8a1 1 0 0 0
              1 1h12a1 1 0 0 0 1-1v-8H5zm5 2h4v2h-4v-2z"/>
          </symbol>
          <symbol id="i-app" viewBox="0 0 24 24">
            <path d="M12 2 3 7v10l9 5 9-5V7l-9-5zm0 2.3 6.5 3.6L12 11.5 5.5 7.9 12 4.3zM5 9.6l6 3.4v6.6l-6-3.3V9.6z"/>
          </symbol>
          <symbol id="i-doc" viewBox="0 0 24 24">
            <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2z
              m-3-5V3.5L18.5 9H13z"/>
          </symbol>
          <symbol id="i-code" viewBox="0 0 24 24">
            <path d="M9.4 16.6 4.8 12l4.6-4.6L8 6l-6 6 6 6 1.4-1.4zm5.2 0 4.6-4.6-4.6-4.6L16 6l6 6-6 6-1.4-1.4z"/>
          </symbol>
          <symbol id="i-up" viewBox="0 0 24 24">
            <path d="M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20v-2z"/>
          </symbol>
          <symbol id="i-dl" viewBox="0 0 24 24">
            <path d="M5 20h14v-2H5v2zM19 9h-4V3H9v6H5l7 7 7-7z"/>
          </symbol>
          <symbol id="i-pen" viewBox="0 0 24 24">
            <path d="M3 17.2V21h3.8L18 9.8 14.2 6 3 17.2zM20.7 7.1a1 1 0 0 0 0-1.4l-2.4-2.4a1 1 0 0 0-1.4 0L15
              5.2 18.8 9l1.9-1.9z"/>
          </symbol>
          <symbol id="i-x" viewBox="0 0 24 24">
            <path d="M19 6.4 17.6 5 12 10.6 6.4 5 5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12z"/>
          </symbol>
          <symbol id="i-up-arrow" viewBox="0 0 24 24">
            <path d="M9 16h6v-6h4l-7-7-7 7h4v6zm-4 2h14v2H5z"/>
          </symbol>
          <symbol id="i-plus" viewBox="0 0 24 24">
            <path d="M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"/>
          </symbol>
          <symbol id="i-check" viewBox="0 0 24 24">
            <path d="M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2z"/>
          </symbol>
          <symbol id="i-eye" viewBox="0 0 24 24">
            <path d="M12 5C7 5 2.7 8.1 1 12c1.7 3.9 6 7 11 7s9.3-3.1 11-7c-1.7-3.9-6-7-11-7zm0 12a5 5 0 1 1
              0-10 5 5 0 0 1 0 10zm0-2a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"/>
          </symbol>
          <symbol id="i-refresh" viewBox="0 0 24 24">
            <path d="M17.6 6.4A8 8 0 1 0 20 12h-2a6 6 0 1 1-1.8-4.2L13 11h8V3l-3.4 3.4z"/>
          </symbol>
          <symbol id="i-tree" viewBox="0 0 24 24">
            <path d="M3 5h6v2H3zm0 6h6v2H3zm0 6h6v2H3zM12 8l4 4-4 4v-3H9v-2h3V8z"/>
          </symbol>
          <symbol id="i-zip" viewBox="0 0 24 24">
            <path d="M20 4H4a1 1 0 0 0-1 1v3a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1V5a1 1 0 0 0-1-1zM5 11v8a1 1 0 0 0
              1 1h12a1 1 0 0 0 1-1v-8H5zm5 2h4v2h-4v-2zM10 3h2v2h-2zm2 4h2v2h-2z"/>
          </symbol>
          <symbol id="i-play" viewBox="0 0 24 24">
            <path d="M8 5v14l11-7z"/>
          </symbol>
          <symbol id="i-prev" viewBox="0 0 24 24">
            <path d="M15.4 6 8 12l7.4 6V6zM6 6h2v12H6z"/>
          </symbol>
          <symbol id="i-next" viewBox="0 0 24 24">
            <path d="M8.6 6 16 12l-7.4 6V6zM16 6h2v12h-2z"/>
          </symbol>
          <symbol id="i-slide" viewBox="0 0 24 24">
            <path d="M3 4h18v12H3zm0 14h18v2H3zM10 7v6l5-3z"/>
          </symbol>
          <symbol id="i-fs" viewBox="0 0 24 24">
            <path d="M4 4h6v2H6v4H4zm10 0h6v6h-2V6h-4zM4 14h2v4h4v2H4zm14 0h2v6h-6v-2h4z"/>
          </symbol>
          <symbol id="i-save" viewBox="0 0 24 24">
            <path d="M17 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V7l-4-4zM12 19a3 3 0 1 1 0-6
              3 3 0 0 1 0 6zM7 4h7v4H7z"/>
          </symbol>
          <symbol id="i-edit" viewBox="0 0 24 24">
            <path d="M3 17.2V21h3.8L18 9.8 14.2 6 3 17.2zM20.7 7.1a1 1 0 0 0 0-1.4l-2.4-2.4a1 1 0 0 0-1.4 0L15
              5.2 18.8 9l1.9-1.9z"/>
          </symbol>
          <symbol id="i-wrap" viewBox="0 0 24 24">
            <path d="M3 5h18v2H3zm0 5h12v2H3zm0 5h9v2H3zm12-1 4 3-4 3v-2h-3v-2h3z"/>
          </symbol>
          <symbol id="i-copy" viewBox="0 0 24 24">
            <path d="M16 1H4v14h2V3h10zm3 4H8v16h11V5zm-2 14H10V7h7z"/>
          </symbol>
          <symbol id="i-move" viewBox="0 0 24 24">
            <path d="M3 5h7l2 2h9v12H3zm4 8h6v-2H7v2zm8 0 3-3v6z"/>
          </symbol>
        </svg>
    """.trimIndent()
}
