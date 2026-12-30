package com.sally.macro;
interface IMacro {
  void start(in String[] args) = 1;
  void stop() = 2;
  String status() = 3;
  String shell(in String[] args) = 4;
  void destroy() = 16777114;
}
