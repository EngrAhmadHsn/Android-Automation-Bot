"""
Mobile equivalent of the desktop scripts' locate_and_click() image search.

Kotlin captures a screen frame (via MediaProjection) and a template
(decoded from assets), converts both to raw RGBA byte buffers, and calls
find_template() here. This mirrors pyautogui.locateOnScreen(image,
confidence=...) but works on a frame Kotlin handed us instead of grabbing
the screen itself (Android has no cross-app screen-read API like that;
MediaProjection is the sanctioned way to get pixels).
"""

import numpy as np
import cv2


def find_template(frame_bytes, frame_w, frame_h,
                   template_bytes, template_w, template_h,
                   confidence=0.8):
    """
    Returns (found: bool, x: int, y: int, score: float)
    x, y are the CENTER of the best match in frame coordinates,
    equivalent to pyautogui.center(position) on the old desktop code.
    """
    frame = np.frombuffer(bytes(frame_bytes), dtype=np.uint8).reshape((frame_h, frame_w, 4))
    template = np.frombuffer(bytes(template_bytes), dtype=np.uint8).reshape((template_h, template_w, 4))

    if template_w > frame_w or template_h > frame_h:
        return False, 0, 0, 0.0

    frame_gray = cv2.cvtColor(frame, cv2.COLOR_RGBA2GRAY)
    template_gray = cv2.cvtColor(template, cv2.COLOR_RGBA2GRAY)

    result = cv2.matchTemplate(frame_gray, template_gray, cv2.TM_CCOEFF_NORMED)
    _min_val, max_val, _min_loc, max_loc = cv2.minMaxLoc(result)

    if max_val >= confidence:
        center_x = max_loc[0] + template_w // 2
        center_y = max_loc[1] + template_h // 2
        return True, int(center_x), int(center_y), float(max_val)

    return False, 0, 0, float(max_val)
