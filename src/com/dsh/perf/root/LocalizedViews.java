package com.dsh.perf.root;

import android.content.Context;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

/**
 * 统一文本入口：所有普通控件 setText/hint 都先经过 En。用户输入和系统输出仍是
 * 原始内容；只有英文资源里存在的界面片段会被翻译，未知的数据不会丢失。
 */
final class LTextView extends TextView {
    LTextView(Context c) { super(c); }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(En.t(getContext(), text), type);
    }

    @Override
    public void setContentDescription(CharSequence text) {
        super.setContentDescription(En.t(getContext(), text));
    }
}

final class LButton extends Button {
    LButton(Context c) { super(c); }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(En.t(getContext(), text), type);
    }

    @Override
    public void setContentDescription(CharSequence text) {
        super.setContentDescription(En.t(getContext(), text));
    }
}

final class LCheckBox extends CheckBox {
    LCheckBox(Context c) { super(c); }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(En.t(getContext(), text), type);
    }
}

final class LEditText extends EditText {
    LEditText(Context c) { super(c); }
}
