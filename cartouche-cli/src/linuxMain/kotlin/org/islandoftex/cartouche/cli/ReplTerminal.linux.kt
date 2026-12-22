// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.BRKINT
import platform.posix.CS8
import platform.posix.ECHO
import platform.posix.ICANON
import platform.posix.ICRNL
import platform.posix.IEXTEN
import platform.posix.INPCK
import platform.posix.ISIG
import platform.posix.ISTRIP
import platform.posix.IXON
import platform.posix.OPOST
import platform.posix.TCSANOW
import platform.posix.TIOCGWINSZ
import platform.posix.ioctl
import platform.posix.isatty
import platform.posix.read
import platform.posix.tcgetattr
import platform.posix.tcsetattr
import platform.posix.termios
import platform.posix.winsize
import platform.posix.write

private data class SavedTermios(
    val lflag: platform.posix.tcflag_t,
    val iflag: platform.posix.tcflag_t,
    val oflag: platform.posix.tcflag_t,
    val cflag: platform.posix.tcflag_t,
)

private object PosixReplTerminal : ReplTerminal {
    override fun enableRawMode(): ReplRawState? {
        if (isatty(STDIN_FD) != 1) {
            return null
        }
        return memScoped {
            val terminal = alloc<termios>()
            if (tcgetattr(STDIN_FD, terminal.ptr) != 0) {
                null
            } else {
                val saved =
                    SavedTermios(
                        lflag = terminal.c_lflag,
                        iflag = terminal.c_iflag,
                        oflag = terminal.c_oflag,
                        cflag = terminal.c_cflag,
                    )
                val localMask = ECHO or ICANON or ISIG or IEXTEN
                terminal.c_lflag = (terminal.c_lflag.toInt() and localMask.inv()).convert()
                val inputMask = BRKINT or ICRNL or INPCK or ISTRIP or IXON
                terminal.c_iflag = (terminal.c_iflag.toInt() and inputMask.inv()).convert()
                terminal.c_oflag = (terminal.c_oflag.toInt() and OPOST.inv()).convert()
                terminal.c_cflag = (terminal.c_cflag.toInt() or CS8).convert()
                if (tcsetattr(STDIN_FD, TCSANOW, terminal.ptr) != 0) {
                    null
                } else {
                    ReplRawState(saved)
                }
            }
        }
    }

    override fun restore(state: ReplRawState) {
        val saved = state.handle as? SavedTermios ?: return
        memScoped {
            val terminal = alloc<termios>()
            if (tcgetattr(STDIN_FD, terminal.ptr) != 0) {
                return@memScoped
            }
            terminal.c_lflag = saved.lflag
            terminal.c_iflag = saved.iflag
            terminal.c_oflag = saved.oflag
            terminal.c_cflag = saved.cflag
            tcsetattr(STDIN_FD, TCSANOW, terminal.ptr)
        }
    }

    override fun readByte(): Int {
        val buffer = ByteArray(1)
        val count = buffer.usePinned { pinned -> read(STDIN_FD, pinned.addressOf(0), 1u) }
        return when {
            count > 0 -> buffer[0].toInt() and BYTE_MASK
            count == 0L -> REPL_READ_EOF
            else -> REPL_READ_FAILURE
        }
    }

    override fun write(bytes: ByteArray) {
        if (bytes.isEmpty()) {
            return
        }
        bytes.usePinned { pinned -> write(STDOUT_FD, pinned.addressOf(0), bytes.size.toULong()) }
    }

    override fun width(): Int {
        memScoped {
            val size = alloc<winsize>()
            if (ioctl(STDOUT_FD, TIOCGWINSZ.convert(), size.ptr) == 0 && size.ws_col > 0u) {
                return size.ws_col.toInt()
            }
        }
        return DEFAULT_WIDTH
    }

    private const val STDIN_FD = 0
    private const val STDOUT_FD = 1
    private const val BYTE_MASK = 0xFF
    private const val DEFAULT_WIDTH = 80
}

internal actual fun platformReplTerminal(): ReplTerminal? =
    if (isatty(0) == 1 && isatty(1) == 1) {
        PosixReplTerminal
    } else {
        null
    }
