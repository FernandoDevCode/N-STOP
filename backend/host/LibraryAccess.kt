package com.sonora.music

import com.metrolist.android.App
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.state.GlobalYouTube
import org.koin.android.ext.android.get

fun App.importMatcher() = PlaylistImportManager(get<MusicDatabase>(), GlobalYouTube.repository)
