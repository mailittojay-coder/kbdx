package com.kdbxvault.ui

import app.keemobile.kotpass.constants.PredefinedIcon
import app.keemobile.kotpass.constants.PredefinedIcon.*

/** Emoji stand-ins for KeePass's 69 standard icons (keeps the APK free of image assets). */
fun PredefinedIcon.emoji(): String = when (this) {
    Key, MultiKeys, UserKey -> "🔑"
    World, WorldSocket, WorldStar, WorldComputer -> "🌐"
    Warning, EnergyCareful -> "⚠️"
    NetworkServer, Monitor, Screen -> "🖥️"
    MarkedDirectory, Folder, FolderOpen, FolderPackage -> "📁"
    UserCommunication, IRCommunication -> "💬"
    Parts, Tool, Configuration, Settings -> "⚙️"
    Notepad, Note, PaperNew, PaperReady, PaperQ, PaperFlag, Pen -> "📝"
    Identity -> "🪪"
    Digicam, Thumbnail -> "📷"
    Energy -> "⚡"
    Scanner, Printer -> "🖨️"
    CDRom, Disk, Drive, Memory -> "💾"
    Email, EmailBox, EmailSearch -> "✉️"
    TerminalEncrypted, Console, Run -> "⌨️"
    ProgramIcons, DriveWindows -> "💻"
    Archive, Package -> "📦"
    HomeBanking, Money -> "🏦"
    Clock -> "🕒"
    TrashBin -> "🗑️"
    Expired -> "⌛"
    Info -> "ℹ️"
    LockOpen -> "🔓"
    PaperLocked -> "🔒"
    Checked -> "✅"
    Book, Wiki -> "📖"
    PredefinedIcon.List -> "📋"
    Home -> "🏠"
    Star -> "⭐"
    Tux -> "🐧"
    Feather -> "🪶"
    Apple -> "🍎"
    Certificate -> "📜"
    BlackBerry -> "📱"
    else -> "🔑"
}

/** A selection of icons users can pick in the entry editor. */
val PICKABLE_ICONS = listOf(
    Key, World, Email, HomeBanking, Money, NetworkServer, ProgramIcons, Identity, Configuration,
    Note, Book, Star, Home, Warning, Certificate, Clock, BlackBerry, Archive, Console, Apple, Tux
)
