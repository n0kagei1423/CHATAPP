package com.chatapp.common.model;

import java.util.List;

public record GroupInfo(String groupId, String groupName, String creator, List<String> members) {
    @Override
    public String toString() {
        return "# " + groupName + " (" + members.size() + ")";
    }
}
