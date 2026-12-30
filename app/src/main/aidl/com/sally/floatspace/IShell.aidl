package com.sally.floatspace;
import android.view.Surface;
import android.view.MotionEvent;

interface IShell {
  int create(in Surface surface, int w, int h, int dpi) = 1;
  void setSurface(in Surface surface) = 2;
  String launch(String component) = 3;
  oneway void touch(in MotionEvent e) = 4;
  oneway void back() = 5;
  void release() = 6;
  void destroy() = 16777114;
}
