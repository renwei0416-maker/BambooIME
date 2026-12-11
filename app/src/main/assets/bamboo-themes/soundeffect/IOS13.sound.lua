return {
    name = "iOS 13",
    folder = "ios13",
    sound = { "click.ogg", "space.ogg", "enter.ogg", "del.ogg" },
    keyset = {
        { keys = { "KEYCODE_SPACE" }, sounds = { 1 } },
        { keys = { "KEYCODE_ENTER" }, sounds = { 2 } },
        { keys = { "KEYCODE_DEL" }, sounds = { 3 } },
        { min = "KEYCODE_A", max = "KEYCODE_Z", in_order = true, sounds = { 0 } },
    },
}