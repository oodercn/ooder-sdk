package net.ooder.config;

import com.alibaba.fastjson2.annotation.JSONType;
import net.ooder.common.JDSException;

import java.util.Collection;

@JSONType(ignores = {"cancelled", "done", "isCancelled", "isDone"})
public class ListResultModel<T extends Collection> extends ResultModel<T> {

    // 继承ResultModel的@JSONType(ignores)配置，无需自定义ObjectWriter

    public Integer size = -1;

    public int getSize() {
        if (size == -1) {
            try {
                T object = this.get();
                if (object != null) {
                    size = (object).size();
                } else {
                    size = 0;
                }

            } catch (JDSException e) {
                //e.printStackTrace();
                size = 0;
            }
        }
        ;
        return size;
    }

    @Override
    public T get() throws JDSException {
        return super.get();
    }


    @Override
    public T getData() {
        return super.getData();
    }

    public void setSize(int size) {
        this.size = size;
    }

}
