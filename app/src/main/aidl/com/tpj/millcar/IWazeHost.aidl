package com.tpj.millcar;

import android.view.Surface;
import android.view.MotionEvent;

// A Shizuku (shell) folyamatban futó szolgáltatás: virtuális kijelző a MillCar keretében.
interface IWazeHost {
    void destroy() = 16777114;
    int start(in Surface surface, int width, int height, int dpi) = 1;
    void setSurface(in Surface surface) = 2;
    void resize(int width, int height, int dpi) = 3;
    String launch(String component) = 4;
    oneway void touch(in MotionEvent ev) = 5;
    oneway void key(int keyCode) = 6;
    String status() = 7;
}
