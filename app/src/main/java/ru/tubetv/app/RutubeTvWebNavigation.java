package ru.tubetv.app;

import android.view.KeyEvent;

/** Remote navigation for the RUTUBE login page; it never reads form values. */
final class RutubeTvWebNavigation {
    private RutubeTvWebNavigation() { }

    static final String FOCUS_STYLE = "(function(){if(document.getElementById('russtube-tv-focus'))return;"
            + "var s=document.createElement('style');s.id='russtube-tv-focus';"
            + "s.textContent=':focus{outline:3px solid #00dce6!important;outline-offset:3px!important}';"
            + "(document.head||document.documentElement).appendChild(s)})()";

    private static final String ELEMENTS = "var root=location.hostname==='auth.gid.ru'?document:"
            + "document.querySelector('[aria-modal=\"true\"]')"
            + "||document.querySelector('dialog[open]')||document;"
            + "var items=Array.prototype.filter.call(root.querySelectorAll("
            + "'a[href],button,input:not([type=hidden]),textarea,select,iframe,"
            + "[role=button],[role=link],[tabindex],label[for]'),function(e){"
            + "var r=e.getBoundingClientRect(),s=getComputedStyle(e);"
            + "return r.width>0&&r.height>0&&s.visibility!=='hidden'"
            + "&&s.display!=='none'&&!e.disabled&&!e.closest('[aria-hidden=\"true\"]')"
            + "});";

    static boolean isDirection(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    static String focusFirst() {
        return "(function(){" + ELEMENTS
                + "var preferred=location.hostname==='auth.gid.ru'?items.find(function(e){"
                + "return e.matches('input[type=tel],input[autocomplete=tel],input[inputmode=tel]')"
                + "})||items.find(function(e){return e.matches('input:not([type=hidden])')})"
                + ":null;"
                + "var e=preferred||(items.indexOf(document.activeElement)<0"
                + "?items[0]:document.activeElement);"
                + "if(e){e.focus();e.scrollIntoView({block:'center',inline:'nearest'});}"
                + "return !!e})()";
    }

    static String move(int keyCode) {
        boolean forward = keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean horizontal = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        return "(function(){" + ELEMENTS
                + "var active=document.activeElement;"
                + (horizontal ? "if(active&&/^(INPUT|TEXTAREA)$/.test(active.tagName)"
                + "&&typeof active.selectionStart==='number'){try{"
                + "var p=active.selectionStart+" + (forward ? "1" : "-1") + ";"
                + "active.setSelectionRange(Math.max(0,p),Math.max(0,p));return 'moved';"
                + "}catch(ignore){}}" : "")
                + "var i=items.indexOf(active),next=i+" + (forward ? "1" : "-1") + ";"
                + "if(i<0)next=" + (forward ? "0" : "items.length-1") + ";"
                + "if(next<0)return 'exit';"
                + "if(next>=items.length)return 'scrollDown';"
                + "var e=items[next];if(!e)return '" + (forward ? "scrollDown" : "scrollUp") + "';"
                + "e.focus();e.scrollIntoView({block:'center',inline:'nearest'});return 'moved'"
                + "})()";
    }

    static String activate() {
        return "(function(){var e=document.activeElement;if(!e||e===document.body)"
                + "return 'none';"
                + "if(/^(INPUT|TEXTAREA)$/.test(e.tagName)||e.isContentEditable){"
                + "e.scrollIntoView({block:'center',inline:'nearest'});"
                + "var r=e.getBoundingClientRect();"
                + "return {kind:'input',x:(r.left+r.width/2)/innerWidth,"
                + "y:(r.top+r.height/2)/innerHeight};}"
                + "e.click();return 'clicked'})()";
    }
}
