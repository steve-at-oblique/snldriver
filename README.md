# SNL 2.5.0 — Serial Network Link for the Sinclair QL

SNL lets you use up to eight folders on another computer as QL drives
`snl1_` through `snl8_`. You can load programs, save files and copy
between drives using the usual QL commands. The folders can be local or
on a mounted network share. You can also [browse WIN and MDV images](#using-win-and-mdv-images)
and copy files out of them.

You need the [SNL driver](bin/snldriver2_5_0_bin) on the QL and the
[SNL daemon](snl_serial_w2k) on the computer that stores your files
(the host). SNL uses SER2. SER1 remains available for a keyboard or
another serial device.

## Faster transfers on the USB version of QIMSI Gold

**USB acceleration requires a QIMSI Gold with built-in USB serial support
on SER2.** Some QIMSI Gold models lack this feature. The USB setup
instructions and performance figures apply only to USB-equipped models.

On the USB version running stock SMSQ/E 3.43, SNL enables acceleration
automatically. In our tests, the QL read files **5.7 times as fast** and
wrote them **4.1 times as fast** as it did using standard SER2 I/O.
Reading 10 MiB took 21 seconds instead of two minutes. Writing the same
amount took 19 seconds instead of 78. No extra commands are needed.

The same driver works on all three configurations below.

| Your QL | What to expect |
|---|---|
| QIMSI Gold (USB version) with SMSQ/E 3.43 | About 488 KiB/s reading and 539 KiB/s writing with full acceleration. |
| QIMSI Gold (USB version) with Minerva4Q68 | About 140 KiB/s reading and 602 KiB/s writing. SNL sets up the receive buffer automatically. |
| Original 128K Sinclair QL with QDOS | Uses the built-in SER2 port at 9600 baud. A USB-to-serial adapter on the host does not increase the QL’s serial speed. |

The USB speeds in the table are medians from three runs with a Linux
Mint host. Each run wrote and read 256 KiB 40 times. Speeds can vary
with the host and storage, especially on network shares.

**Upgrading from 2.41?** Keep your existing `snl_config.json`. Stop the
old daemon and start `snl_serial_w2k` from the same folder. Reset the QL
and [load the new driver](#2-install-the-ql-driver). Update your BOOT
file if it loads the old driver.

## 1. Set up the host

Install Python 3 and pyserial. Linux is the tested host platform. Windows
support is experimental, especially when renaming open files. Open a terminal in the SNL folder containing
`snl_serial_w2k`. Run all host commands from that folder.

| QL connection | Configuration to copy | Linux port example | RTS/CTS |
|---|---|---|---|
| Original 128K QL with QDOS, SER2 and a USB-to-serial adapter | [snl_configUSB0.json](snl_configUSB0.json) | `/dev/ttyUSB0` | On |
| QIMSI Gold (USB version) with SMSQ/E or Minerva4Q68 | [snl_configACM0.json](snl_configACM0.json) | `/dev/ttyACM0` | Off |

For the original QL, use a cable with hardware handshaking and set both
ends to 9600 baud, eight data bits, no parity and two stop bits.

For the USB version of QIMSI Gold, leave the USB settings in the example
file unchanged apart from the port name. Minerva4Q68 requires native SER2
USB support and QIMSI Gold firmware v1.20 or later.

### Configure the drives

For a first installation, copy the configuration for your connection to
`snl_config.json`. Edit `serial_port` to match your host. On Windows, look
up the COM port in Device Manager and use a name such as `COM3`.

The examples map `snl1_` through `snl6_` to folders named `drive1` through
`drive6`. The startup commands below create these folders. To use existing
folders instead, edit the `drives` entries. For example, to keep `snl1_`
local and put `snl8_` on a network share, replace the value of `drives`
with this object, keeping the other settings intact.

```json
{
  "1": "./drive1",
  "8": "/mnt/documents/ql"
}
```

Mount the share on the host first. Use its filesystem path, such as
`/mnt/documents/ql`. SNL cannot open an `smb://` URL. The user running
the daemon needs permission to access each folder. Relative paths start
in the folder where you launch the daemon. Use full paths instead of
`~`. On Windows, forward slashes work in JSON, for example `C:/QL/drive1`.

### Start the daemon

If you need to [send the driver over SER2](#install-over-ser2-on-an-original-ql),
complete that transfer before starting the daemon. Only one program can
use the host serial port at a time.

**Linux** — Install pyserial through your package manager or Python
environment, then run

```sh
mkdir -p drive1 drive2 drive3 drive4 drive5 drive6
python3 -u snl_serial_w2k
```

**Windows PowerShell** — Install pyserial once with `py -m pip install pyserial`,
then run

```powershell
New-Item -ItemType Directory -Force -Path drive1,drive2,drive3,drive4,drive5,drive6
py -u snl_serial_w2k
```

Leave the daemon running while you use SNL. After changing the
configuration, close any open SNL files, press Ctrl-C in the host terminal
and start the daemon again.

## 2. Install the QL driver

Choose **one** of the following methods. Reset the QL before replacing
an installed driver.

### Install from a QL drive

Copy `snldriver2_5_0_bin` from the `bin` folder to a drive the QL can
already access. Substitute your drive name for `win1_` below.
On SMSQ/E or with Toolkit II, enter

```basic
LRESPR win1_snldriver2_5_0_bin
```

On stock QDOS, enter

```basic
BAUD 9600
base=RESPR(7000)
LBYTES win1_snldriver2_5_0_bin,base
CALL base
```

Once this works, you can add the appropriate commands to your BOOT file.

### Install over SER2 on an original QL

If the QL has no other storage, stop the daemon and reset the QL. Enter

```basic
BAUD 9600
base=RESPR(7000)
LBYTES SER2H,base
```

While the QL waits, run the following on the Linux host, substituting your
serial port if necessary.

```sh
python3 tools/qltransfer_bin bin/snldriver2_5_0_bin --port /dev/ttyUSB0
```

Wait for the QL prompt to return. If the transfer succeeded, enter
`CALL base` on the QL and start the daemon on the host. If the transfer
failed, reset the QL and repeat the transfer before using `CALL`.

## 3. Use your SNL drives

Check for the banner `SNL Device driver V2.5.0`. With the daemon running,
list the first drive.

```basic
DIR snl1_
```

Try putting a file called `hello_bas` in the host's `drive1` folder.
Run `DIR snl1_` again to see it. If it contains a SuperBASIC program,
you can load it with `LOAD snl1_hello_bas`.

| Task | QL command |
|---|---|
| List files starting with `s` | `DIR snl1_s` |
| List a subdirectory | `DIR snl1_games_` |
| Save the current BASIC program under a new name | `SAVE snl1_demo_bas` |
| Copy a file between drives | `COPY snl1_demo_bas TO snl2_demo_bas` |
| Run an executable | `EXEC snl1_monitor` |
| Delete the copy | `DELETE snl2_demo_bas` |

Use underscores for QDOS directories. Dots in host filenames stay literal.
Quote names when required by SuperBASIC. Keep paths within 36 characters
after the device prefix. On stock QDOS, Toolkit II adds commands such as
`MAKE_DIR`. See [working with directories](docs/LEVEL2_DIRECTORIES.md).

### Using WIN and MDV images

SNL opens QLWA hard disk images (`.win` or `_win`) and QLAY Microdrive
images (`.mdv` or `_mdv`) as **read-only directories**. You can list
their contents and load programs directly. To edit a file, copy it to a
writable drive first.

#### Browse images in a folder

**QL Files** shows MDV images as directories. Double-click an image to
browse the files inside it.

Using the sample drive mappings, put `system_win` and `games_mdv` in the
host's `drive1` folder. On the QL, list the folder and then each image.

```basic
DIR snl1_
DIR snl1_system_win_
DIR snl1_games_mdv_
```

Append the filename shown by `DIR` after the image name and underscore.
For example, if the WIN image contains `boot` and the MDV image contains
`demo_bas`, you can copy both files to `snl2_` and load the BASIC program.

```basic
COPY snl1_system_win_boot TO snl2_winboot
COPY snl1_games_mdv_demo_bas TO snl2_demo_bas
LOAD snl2_demo_bas
```

Keep the spelling of the image filename. For example, if the host file
is named `games.mdv`, use `DIR "snl1_games.mdv_"`.

#### Give a WIN image its own drive

You can also map a WIN image directly to an SNL drive. For example,
add a `"7"` entry to `drives` in `snl_config.json`. Here is an example
of the `drives` object with a writable folder and a read-only WIN image.

```json
{
  "2": "./drive2",
  "7": "/home/steve/QLWA.WIN"
}
```

Keep your other drive entries, substitute the path to your image and
restart the daemon. If the image contains `boot`, you can copy it directly
from `snl7_` to the writable folder.

```basic
DIR snl7_
COPY snl7_boot TO snl2_bootcopy
```

Direct drive mapping is available only for WIN images. For MDV images,
map the folder containing the image and use the image name as shown above.

### Copying and backing up files

Use `COPY` or `WCOPY` to preserve QDOS headers. `COPY_N` omits them.
When backing up or moving files on the host, include the hidden
`.snl_headers` folder alongside the files. It holds information such as
file type, dates and executable data space. QL Zip and Unzip can also
preserve this information when moving files between operating systems.

## Troubleshooting

**Transmission error or no response to DIR**

Check that the daemon is running on the correct port and that no other
program is using it. On the original QL, check the handshake wires and
`BAUD 9600`. If the daemon stopped, restart it and retry `DIR snl1_`.
You can usually continue without resetting the QL.

**Small files work but larger transfers fail**

Check the host command. SNL 2.5.0 uses `snl_serial_w2k` for larger
transfers. Stop the older `snl_serial` daemon before starting it.

**A copy stopped halfway through**

Restart the daemon if needed and check the destination. An interrupted
copy can leave a partial file. Repeat the copy to a fresh name and
verify it before deleting the source.

**A drive is missing or a network folder looks empty**

Check the drive number and folder path in `snl_config.json`. On the host,
confirm the share is mounted and you can list the folder from the account
running the daemon. Restart the daemon after changing a mapping.

**An image appears as a file or some entries are missing**

Check the image format and filename ending. Renaming a file does not
convert its format. The 36-character QDOS limit includes the image name,
the separating underscore and the filename inside the image. Shorten the
image name or map a WIN image directly to a drive to make more room.

**On the USB version of QIMSI Gold, the banner says `SNL SER2 unrecognised build - native I/O`**

SNL has selected the operating system's serial routines. You can use the
drives normally, though transfers may be slower. On supported SMSQ/E 3.43
systems, `SNL SER2 direct TX + ring RX + fast IRQ enabled` confirms full
acceleration. Minerva4Q68 configures its receive buffer automatically.

**An executable no longer runs after a host-side copy**

Check that you copied its QDOS metadata. Try transferring it again with
QL `COPY` or a QL Zip archive.

**Out of memory on a 128K QL**

Close unused channels and unload other programs. Applications such as
Unzip may need more free memory than is available.

**Need more detail?** Set `"trace": true` in `snl_config.json`, restart
the daemon and repeat the failing command. Check the host terminal for
the error, then turn tracing off and restart the daemon.

## Related Projects

Interested in more software for the Sinclair QL? Visit my [GitHub profile](https://github.com/steve-at-oblique) for a collection of my other QL projects.

## Copyright

Copyright 2026 Steve Jennen. See [LICENSE](LICENSE) for the BSD 2-Clause license.
