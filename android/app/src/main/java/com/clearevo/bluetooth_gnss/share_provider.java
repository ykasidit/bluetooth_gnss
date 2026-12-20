package com.clearevo.bluetooth_gnss;

import androidx.core.content.FileProvider;

/**
 * The files the web screen shares (shell_calls share_file / share_files), authority
 * <applicationId>.files, paths in res/xml/share_paths.xml. Its own class so the manifest merger never
 * meets a library's androidx FileProvider entry (share_plus declares its own subclass beside it).
 */
public final class share_provider extends FileProvider {
}
