package com.sally.floatspace;
import android.view.Surface;
import android.view.MotionEvent;

interface IShell {
  int create(in Surface surface, int w, int h, int dpi) = 1;
  void setSurface(int id, in Surface surface) = 2;
  String launch(int id, String component) = 3;
  oneway void touch(int id, in MotionEvent e) = 4;
  oneway void back(int id) = 5;
  void release(int id, String pkg) = 6;
  void resize(int id, int w, int h, int dpi) = 7;
  void prepare() = 8;
  void destroy() = 16777114;
}
