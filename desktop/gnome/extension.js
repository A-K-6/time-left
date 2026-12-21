import Gio from 'gi://Gio';
import Shell from 'gi://Shell';
import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

const api = `<node><interface name="org.gnome.Shell.Extensions.TimeLeft">
    <method name="FocusedApp"><arg type="s" direction="out"/></method>
</interface></node>`;

export default class TimeLeft extends Extension {
    enable() {
        this._service = Gio.DBusExportedObject.wrapJSObject(api, this);
        this._service.export(Gio.DBus.session, '/org/gnome/Shell/Extensions/TimeLeft');
    }

    disable() {
        this._service.unexport();
        this._service = null;
    }

    FocusedApp() {
        if (Main.sessionMode.currentMode !== 'user' && Main.sessionMode.parentMode !== 'user')
            return '{}';
        if (Main.sessionMode.isLocked || Main.sessionMode.isGreeter ||
            Main.screenShield?.active || Main.overview?.visible ||
            global.backend.get_core_idle_monitor().get_idletime() >= 60000)
            return '{}';
        // Never use a window title as a fallback for a missing desktop entry.
        const entry = Shell.WindowTracker.get_default().focus_app?.get_app_info();
        const id = entry?.get_id();
        return id ? JSON.stringify({id, name: entry.get_display_name()}) : '{}';
    }
}
